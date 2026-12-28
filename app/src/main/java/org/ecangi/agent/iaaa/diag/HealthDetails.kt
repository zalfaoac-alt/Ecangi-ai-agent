package org.ecangi.agent.iaaa.diag

import android.content.Context
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject

/** The read-only additions to Health; a failed read is never shown as a clean report or zero spend. */
internal data class HealthDetails(val failures: List<ToolFailureHistory.Group>?, val spend: Map<Provider, SpendMeter.Status>?,
                                  val services: List<ServiceState>? = null) {
    enum class Provider(val key: String, val title: String) {
        DEEPSEEK(SpendMeter.DEEPSEEK, "DeepSeek"), COMPOSIO(SpendMeter.COMPOSIO, "Composio")
    }

    companion object {
        fun read(context: Context): HealthDetails {
            val groups = runCatching { Diagnostics.failureHistory(context).all() }.getOrNull()
            val spend = runCatching {
                val store = SpendMeter.Store(context)
                Provider.entries.associateWith { store.status(it.key) }
            }.getOrNull()
            return HealthDetails(groups, spend, runCatching { ServiceList.read(context) }.getOrNull())
        }
    }

    fun line(group: ToolFailureHistory.Group, blockedLabel: String = "Blocked by Eagle"): String =
        "${group.action.title} · ${if (group.code.blocked) "$blockedLabel · " else ""}${group.code.name} · ${group.code.reason} · ${ToolFailureHistory.safeBuild(group.build)} · ${group.count}× · " +
            "${Stamp.full(group.first)} to ${Stamp.full(group.last)}"

    private fun recordedLimitReached(status: SpendMeter.Status): Boolean =
        !status.accountingInvalid && status.month >= 0 && status.budget?.let { status.month >= it } == true

    fun spendLine(provider: Provider, status: SpendMeter.Status): String {
        if (status.accountingInvalid || status.day < 0 || status.month < 0)
            return "${provider.title}: local usage accounting is invalid; paid requests are blocked."
        val day = SpendMeter.usd(status.day) + if (status.unknownToday) " + unpriced usage" else ""
        val month = SpendMeter.usd(status.month) + if (status.unknownMonth) " + unpriced usage" else ""
        val recorded = if (recordedLimitReached(status)) " (reached based on recorded charges)" else ""
        val restriction = when {
            status.budgetSaveFailed -> " · budget update not confirmed; paid requests are blocked"
            status.beyondCounting -> " · usage cannot be bounded; paid requests are blocked"
            status.reached && !recordedLimitReached(status) -> " · cost bound reached; paid requests are blocked"
            else -> ""
        }
        return "${provider.title}: today $day · this month $month · monthly budget " +
            (status.budget?.let(SpendMeter::usd) ?: "not set") + recorded + restriction
    }

    /** The clipboard's allowlisted projection. Never interpolate original incident strings, arguments or messages. */
    fun clipboard(overall: HealthReport.Overall, build: String, last: Long?, open: Int,
                  incidents: List<Incident>? = null, now: Long = System.currentTimeMillis()): String = buildString {
        appendLine("Eagle health summary")
        appendLine("Build: ${ToolFailureHistory.safeBuild(build)} · status: ${overall.name} · open incidents: $open")
        appendLine("Last check: ${last?.let { Stamp.full(it) } ?: "not recorded"}")
        if (incidents == null) appendLine("Open incident breakdown unavailable.")
        else {
            val pending = incidents.filter { it.open }
            val active = pending.filterNot { HealthReport.dormant(it, build, now) }
            appendLine("Open incidents: ${active.size} active, ${pending.size - active.size} dormant (not resolved).")
            appendLine("Active incidents requiring attention (P0–P2): ${active.count { it.severity <= Incident.Severity.P2 }}; advisory (P3–P4): ${active.count { it.severity > Incident.Severity.P2 }}.")
            pending.take(30).forEach { issue ->
                val component = issue.component.takeIf { it in Incident.FILES } ?: "unknown"
                appendLine("- ${issue.severity.name} · $component · ${if (issue in active) "active" else "dormant"} · ${issue.status.name} · last seen ${Stamp.full(issue.lastSeen)}")
            }
            if (pending.size > 30) appendLine("- ${pending.size - 30} further open incidents; see Health.")
        }
        append(markdown())
    }

    fun markdown(): String = buildString {
        appendLine("## Tool failures and refusals")
        appendLine("Eagle refusals and observed failures; owner refusals and cancellations are excluded. Repeats are grouped in 10-minute windows.")
        when {
            failures == null -> appendLine("- Failure history is unavailable.")
            failures.isEmpty() -> appendLine("- No failures recorded in the retained history.")
            else -> failures.forEach { appendLine("- ${line(it)}") }
        }
        appendLine("## Services Eagle depends on")
        appendLine("Learned from Eagle's own requests; nothing is sent only to test a service.")
        when {
            services == null -> appendLine("- The record of the services is unavailable.")
            services.isEmpty() -> appendLine("- No service is set up.")
            else -> services.forEach { appendLine("- ${ServiceList.line(it)}") }
        }
        appendLine("## Local provider spend (not a bill)")
        if (spend == null) appendLine("- Local usage totals are unavailable.")
        else spend.forEach { (key, value) -> appendLine("- ${spendLine(key, value)}") }
    }

    fun json(): JSONObject = JSONObject().put("tool_failure_history_available", failures != null)
        .put("tool_failure_groups", failures?.let { rows ->
            JSONArray(rows.map { JSONObject().put("action", it.action.title).put("code", it.code.name)
                .put("status", if (it.code.blocked) "Blocked by Eagle" else if (it.code == ToolFailureHistory.Code.OUTCOME_UNKNOWN) "Outcome unknown" else "Failed")
                .put("reason", it.code.reason).put("build", ToolFailureHistory.safeBuild(it.build)).put("count", it.count)
                .put("first", Stamp.full(it.first)).put("last", Stamp.full(it.last)) })
        } ?: JSONObject.NULL)
        .put("services", services?.let { all -> JSONArray(all.map { JSONObject().put("service", it.service.label)
            .put("failing", ServiceRules.failing(it)).put("failures_in_a_row", it.failures).put("fault", it.fault?.name ?: JSONObject.NULL)
            .put("last_worked", if (it.worked > 0) Stamp.full(it.worked) else JSONObject.NULL) }) } ?: JSONObject.NULL)
        .put("local_provider_spend", spend?.let { rows -> JSONObject().apply {
            rows.forEach { (provider, data) -> put(provider.key, JSONObject()
                .put("today_usd", SpendMeter.usd(data.day)).put("month_usd", SpendMeter.usd(data.month))
                .put("unknown_today", data.unknownToday).put("unknown_month", data.unknownMonth)
                .put("configured_monthly_budget_usd", data.budget?.let(SpendMeter::usd) ?: JSONObject.NULL)
                .put("budget_reached_on_recorded_charges", recordedLimitReached(data))
                .put("paid_requests_blocked", data.reached || data.beyondCounting)
                .put("budget_save_failed", data.budgetSaveFailed)
                .put("unpriced_usage_unbounded", data.beyondCounting)
                .put("accounting_invalid", data.accountingInvalid || data.day < 0 || data.month < 0)) }
        } } ?: JSONObject.NULL)
}
