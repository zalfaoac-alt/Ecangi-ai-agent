package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.diag.BuildLineage
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Locally exported metadata only. No prompt, answer, tool values, server IDs or provider messages enter a span. */
internal class TurnTrace(version: String, commit: String, private val startedAt: Long, private val selfCheck: Boolean =
    false,
                         private val auditId: UUID? = null) {
    private val version = reportVersion(version)
    private val commit = BuildLineage.fullCommit(commit) ?: "unknown"
    enum class Policy { NOT_DISPATCHED, AUTHORIZED_NATIVE_ROUTE, OWNER_APPROVED, APPROVAL_REFUSED }
    enum class Receipt { NOT_EXECUTED, TRANSPORT_FAILED, RECEIPT_REJECTED, RECEIPT_ACCEPTED }
    private data class Event(val operation: String, val duration: Long, val error: String?, val tool: String? = null,
                             val call: Int? = null, val keys: List<String>? = null, val exposed: Int? = null,
                             val requested: Int? = null, val dispatched: Boolean? = null,
                             val policy: Policy? = null, val receipt: Receipt? = null,
                             val provider: String? = null, val model: String? = null, val cost: Long? = null,
                             val request: Long? = null, val attempt: Int? = null, val transportFailure: Int? = null)
    private val spans = mutableListOf<Event>()
    internal val turnId: UUID = UUID.randomUUID()
    private var toolOrdinal = 0
    private var retries = 0
    private var transportRequests = 0L

    @Synchronized fun newTransportRequest(): Long = ++transportRequests
    private var corrected = false
    private var incident = false
    private var omitted = 0

    @Synchronized fun retry() { if (retries < MAX_SPANS) retries++ }
    @Synchronized fun corrected() { corrected = true }

    /** schema must come only from the registered native definition, not a provider response. */
    @Synchronized fun tool(name: String, supplied: Set<String>, schema: Set<String>, error: String?, duration: Long,
        dispatched: Boolean = true,
                            policy: Policy? = null, receipt: Receipt? = null) {
        val ordinal = ++toolOrdinal
        val tool = reportTool(name)
        val keys = (supplied intersect schema).filter {
            it.length <= 50 && KEY.matches(it) && !SecretFilter.isSecret(it)
        }.sorted().take(40)
        append(Event("execute_tool", duration, error, tool, ordinal, keys, dispatched = dispatched, policy = policy,
            receipt = receipt))
    }

    @Synchronized fun model(exposedTools: Int, duration: Long, error: String?, actualRequests: Int? = null,
                            request: Long? = null, attempt: Int? = null, transportFailure: Int? = null) {
        append(Event("chat", duration, error, exposed = exposedTools.coerceAtLeast(0), requested = actualRequests,
            request = request, attempt = attempt, transportFailure = transportFailure))
    }

    @Synchronized fun provider(provider: String, model: String, duration: Long, error: String?, cost: Long?,
                               request: Long? = null, attempt: Int? = null): Int? {
        return append(Event("chat", duration, error, provider = reportProvider(provider),
            model = reportModel(model), cost = cost?.takeIf { it >= 0 },
            request = request, attempt = attempt))
    }

    @Synchronized fun finish(mode: String?, current: Boolean?, language: String?, error: String?, duration: Long,
        terminal: Boolean = true): JSONObject {
        val envelope = JSONObject().apply {
            put("mode", mode?.takeIf { it == "chat" || it == "research" })
            put("current", current)
            put("language", language?.takeIf { it in LANGUAGES })
        }
        return span("invoke_agent", duration, error)
            .put("when.utc.ms", startedAt).put("app.version", version).put("app.commit", commit)
            .put("trace_version", SCHEMA).put("ruleset_version", AuditRuleRegistry.VERSION)
            .put("otel_semconv_revision", OTEL_GENAI_REVISION)
            .put("turn_id", turnId.toString()).put("audit_id", auditId?.toString())
            .put("trace_complete", terminal && omitted == 0).put("event_count", spans.size + omitted.toLong())
            .put("evidence_status", if (terminal && omitted == 0) "RECORDED" else "INSUFFICIENT_EVIDENCE")
            .put("purpose", if (selfCheck) SelfCheckBoundary.PURPOSE else "normal")
            .put("retry.count", retries).put("corrected", corrected)
            .put("incident", incident || corrected || retries > 0 || error != null)
            .put("omitted_spans", omitted).put("envelope", envelope)
            .put("spans", JSONArray().apply {
                spans.forEachIndexed { index, event ->
                    put(span(event.operation, event.duration, event.error).put("event_index", index)
                        .put("gen_ai.tool.name", event.tool).put("gen_ai.tool.call.id", event.call?.let { "call-$it" })
                        .put("argument.keys", event.keys?.let(::JSONArray)).put("tools.exposed", event.exposed)
                        .put("tool_calls.requested", event.requested).put("dispatched", event.dispatched)
                        .put("event_kind", when {
                            event.tool != null -> "TOOL_ATTEMPT"
                            event.provider != null -> "PROVIDER_TRANSPORT"
                            else -> "MODEL_ATTEMPT"
                        }).put("gen_ai.provider.name", event.provider).put("gen_ai.request.model", event.model)
                        .put("transport.failure.event_index", event.transportFailure)
                        .put("transport.request.ordinal", event.request).put("transport.attempt", event.attempt)
                        .put("cost.usd.micros", event.cost).put("policy_decision", event.policy?.name).put(
                            "execution_status", event.receipt?.name))
                }
            })
    }

    private fun append(event: Event): Int? {
        if (event.error != null) incident = true
        if (spans.size < MAX_SPANS) {
            val index = spans.size
            spans += event
            return index
        }
        if (omitted < Int.MAX_VALUE) omitted++
        return null
    }

    private fun span(operation: String, duration: Long, error: String?) =
        JSONObject().put("gen_ai.operation.name", operation).put("duration.ms", duration.coerceAtLeast(0))
            .put("error.type", error?.let(::reportError))

    companion object {
        internal const val SCHEMA = 1
        // https://github.com/open-telemetry/semantic-conventions-genai/tree/203e363943bd35b0f1d32cc9ba8bc17bb64b181d
        internal const val OTEL_GENAI_REVISION = "203e363943bd35b0f1d32cc9ba8bc17bb64b181d"
        internal fun reportVersion(raw: String): String =
            raw.takeIf { VERSION.matches(it) || EAGLE_VERSION.matches(it) }?.let(SecretFilter::mask) ?: "unknown"
        internal fun reportTool(raw: String): String = raw.takeIf {
            it in TOOLS || org.ecangi.agent.iaaa.governance.ActionGate.knows(it) } ?: "UNKNOWN_TOOL"
        internal fun reportError(raw: String): String? = if (raw.isEmpty()) null else raw.takeIf(ERRORS::contains) ?:
            "UNKNOWN_ERROR"
        private const val MAX_SPANS = 128
        private val VERSION = Regex("[0-9]+(?:\\.[0-9]+){1,3}(?:[-+][A-Za-z0-9.]{1,24})?")
        private val EAGLE_VERSION = Regex("minimal-recovery-[0-9]{1,6}(?:-trial-(?:[a-f0-9]{8}|local))?")
        private val KEY = Regex("[A-Za-z][A-Za-z0-9_]*")
        internal fun reportProvider(provider: String) = provider.takeIf(PROVIDERS::contains) ?: "unknown"
        internal fun reportModel(model: String) = model.takeIf(MODELS::contains) ?: "unknown"
        private val PROVIDERS = setOf("deepseek", "gemini")
        private val MODELS = setOf("deepseek-flash", "deepseek-chat", "deepseek-reasoner", "deepseek-v4-pro",
            "gemini-3.6-flash", "gemini-flash-latest", "gemini-flash-lite-latest")
        private val LANGUAGES = setOf("ar-lb", "ar-msa", "en", "fr")
        private val ERRORS = setOf("STOPPED", "TIMEOUT", "NETWORK", "PROVIDER", "RATE_LIMIT", "AUTH",
            "FORBIDDEN", "UNKNOWN_TOOL", "DUPLICATE_READ_CALL", "SELFCHECK_EFFECT_BLOCKED",
                "APPROVAL_REQUIRED_OR_DENIED",
            "DENIED_BY_OWNER", "APPROVAL_DENIED", "MODULE_DISABLED", "INVALID_ARGUMENT", "INVALID_ARGUMENT_JSON",
            "SEARCH_UNAVAILABLE", "INVALID_QUERY", "OUTCOME_UNKNOWN", "RECEIPT_INVALID", "CANCELLED",
            "BUDGET_REACHED", "HTTP_5XX", "OUTSIDE_EVIDENCE_SCOPE", "OWNER_WANTS_A_PLAN_ONLY", "UNAVAILABLE", "EMPTY",
            "CORRUPT_TRACE", "TRACE_UNREADABLE", "TRACE_HEADER_INVALID", "TRACE_SEQUENCE_INVALID", "TRACE_INCOMPLETE",
                "TRACE_STORE_UNAVAILABLE",
            "FIXTURE_FILE_NOT_SELECTED", "FIXTURE_UNKNOWN_SOURCE")
        private val TOOLS = setOf("get_time", "arithmetic", "web_search", "read_web_page", "read_document",
            "read_saved_file",
            "selfcheck_read_fixture", "selfcheck_read_settings", "save_to_file", "create_document",
            "open_document", "edit_document", "remember", "recall", "forget", "research_library", "use_skill",
                "check_link",
            "connect_dots", "think_deeply", "understand_request", "gmail_list", "gmail_open", "composio_search",
                "composio_connect", "composio_execute",
            "set_alarm", "set_timer", "navigate", "find_nearby", "add_calendar_event", "remind_at", "schedule_daily",
            "cancel_schedule", "watch_start", "watch_stop", "watch_list", "forecast_make", "forecast_list",
                "forecast_settle", "compare_scenarios", "find_patterns",
            "weigh_decision", "person_page", "person_page_write", "self_review", "model_news", "model_compare",
                "model_use", "undo_last_action", "list_schedules", "read_calendar", "find_contact",
                "read_notifications", "compose_message", "dial",
            "screen_read", "screen_tap", "screen_type", "screen_scroll", "screen_back", "screen_home", "open_app",
            "creative_insight", "insight_feedback", "project_list", "project_brief", "project_update", "task_start",
                "goal_plan", "task_status", "youtube_video",
            "photos_find", "photos_albums", "photos_duplicates", "photos_move", "photos_copy", "photos_edit",
                "photos_trash",
            "photos_restore", "photos_describe", "photos_share", "photos_classification_preview")
    }
}
