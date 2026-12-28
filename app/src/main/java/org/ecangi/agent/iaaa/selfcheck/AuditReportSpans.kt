package org.ecangi.agent.iaaa.selfcheck

import org.json.JSONObject
import java.util.Locale

/** Format only known event identities and typed evidence; never render arbitrary trace text. */
private fun spanDetail(event: JSONObject): String {
    val observedCost = (event.opt("cost.usd.micros") as? Number)?.toLong()?.takeIf { it >= 0 }
    val dispatch = event.opt("dispatched") as? Boolean
    val policy = TurnTrace.Policy.entries.firstOrNull { it.name == event.opt("policy_decision") }
    val status = TurnTrace.Receipt.entries.firstOrNull { it.name == event.opt("execution_status") }
    return (dispatch?.let { " · dispatched=$it" } ?: "") +
        (policy?.let { " · ${it.name}" } ?: "") + (status?.let { " · ${it.name}" } ?: "") +
        (observedCost?.let { " · cost=${auditUsd(it)}" } ?: "")
}

private fun spanKind(event: JSONObject): String {
    return when (event.opt("gen_ai.operation.name")) {
        "chat" -> if (event.opt("event_kind") == "PROVIDER_TRANSPORT")
            "transport ${TurnTrace.reportProvider(event.optString("gen_ai.provider.name"))}/" +
                TurnTrace.reportModel(event.optString("gen_ai.request.model")) else "model request"
        "execute_tool" -> TurnTrace.reportTool(event.optString("gen_ai.tool.name"))
        else -> "unknown event"
    }
}

internal fun StringBuilder.renderAuditSpans(row: JSONObject) {
    val spans = row.optJSONArray("spans")
    for (i in 0 until (spans?.length() ?: 0)) {
        val event = spans?.optJSONObject(i) ?: continue
        val kind = spanKind(event)
        val error = TurnTrace.reportError(event.optString("error.type")) ?: "NO_ERROR_CODE"
        val elapsed = (event.opt("duration.ms") as? Number)?.toLong()?.takeIf { it >= 0 }
        appendLine("  ${i + 1}. $kind · $error · ${elapsed?.let { "$it ms" } ?: "timing unavailable"}" +
            spanDetail(event))
    }
}

internal fun auditUsd(micros: Long): String = "$" + String.format(Locale.US, "%.6f", micros / 1_000_000.0)
