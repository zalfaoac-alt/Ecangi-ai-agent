package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.json.JSONArray
import org.json.JSONObject

/** Locally exported metadata only. No prompt, answer, tool values, server IDs or provider messages enter a span. */
internal class TurnTrace(version: String, commit: String, private val startedAt: Long, private val selfCheck: Boolean = false) {
    private val version = version.takeIf { VERSION.matches(it) }?.let(SecretFilter::mask) ?: "unknown"
    private val commit = commit.takeIf { COMMIT.matches(it) }?.let(SecretFilter::mask) ?: "unknown"
    private val spans = JSONArray()
    private var toolOrdinal = 0
    private var retries = 0
    private var corrected = false
    private var incident = false
    private var omitted = 0

    @Synchronized fun retry() { if (retries < MAX_SPANS) retries++ }
    @Synchronized fun corrected() { corrected = true }

    /** schema must come only from the registered native definition, not a provider response. */
    @Synchronized fun tool(name: String, supplied: Set<String>, schema: Set<String>, error: String?, duration: Long) {
        val ordinal = ++toolOrdinal
        val tool = name.takeIf(TOOLS::contains) ?: "UNKNOWN_TOOL"
        val keys = (supplied intersect schema).filter {
            it.length <= 50 && KEY.matches(it) && !SecretFilter.isSecret(it)
        }.sorted().take(40)
        append(span("execute_tool", duration, error).put("gen_ai.tool.name", tool)
            .put("gen_ai.tool.call.id", "call-$ordinal")
            .put("argument.keys", JSONArray(keys)))
    }

    @Synchronized fun model(exposedTools: Int, duration: Long, error: String?) {
        append(span("chat", duration, error).put("tools.exposed", exposedTools.coerceAtLeast(0)))
    }

    @Synchronized fun finish(mode: String?, current: Boolean?, language: String?, error: String?, duration: Long): JSONObject {
        val envelope = JSONObject().apply {
            put("mode", mode?.takeIf { it == "chat" || it == "research" })
            put("current", current)
            put("language", language?.takeIf { it in LANGUAGES })
        }
        return span("invoke_agent", duration, error)
            .put("when.utc.ms", startedAt).put("app.version", version).put("app.commit", commit)
            .put("purpose", if (selfCheck) SelfCheckBoundary.PURPOSE else "normal")
            .put("retry.count", retries).put("corrected", corrected)
            .put("incident", incident || corrected || retries > 0 || error != null)
            .put("omitted_spans", omitted).put("envelope", envelope).put("spans", JSONArray(spans.toString()))
    }

    private fun append(span: JSONObject) {
        if (span.has("error.type")) incident = true
        if (spans.length() < MAX_SPANS) spans.put(span)
        else if (omitted < Int.MAX_VALUE) omitted++
    }

    private fun span(operation: String, duration: Long, error: String?) =
        JSONObject().put("gen_ai.operation.name", operation).put("duration.ms", duration.coerceAtLeast(0))
            .put("error.type", error?.let { if (it in ERRORS) it else "UNKNOWN_ERROR" })

    companion object {
        private const val MAX_SPANS = 128
        private val VERSION = Regex("[0-9]+(?:\\.[0-9]+){1,3}(?:[-+][A-Za-z0-9.]{1,24})?")
        private val COMMIT = Regex("[0-9a-f]{7,64}")
        private val KEY = Regex("[A-Za-z][A-Za-z0-9_]*")
        private val LANGUAGES = setOf("ar-lb", "ar-msa", "en", "fr")
        private val ERRORS = setOf("STOPPED", "TIMEOUT", "NETWORK", "PROVIDER", "RATE_LIMIT", "AUTH",
            "FORBIDDEN", "UNKNOWN_TOOL", "DUPLICATE_READ_CALL", "SELFCHECK_EFFECT_BLOCKED", "APPROVAL_REQUIRED_OR_DENIED",
            "DENIED_BY_OWNER", "APPROVAL_DENIED", "MODULE_DISABLED", "INVALID_ARGUMENT", "INVALID_ARGUMENT_JSON",
            "SEARCH_UNAVAILABLE", "INVALID_QUERY", "OUTCOME_UNKNOWN", "RECEIPT_INVALID", "CANCELLED",
            "BUDGET_REACHED", "HTTP_5XX", "OUTSIDE_EVIDENCE_SCOPE", "UNAVAILABLE", "EMPTY")
        private val TOOLS = setOf("get_time", "arithmetic", "web_search", "read_web_page", "read_document", "read_saved_file",
            "selfcheck_read_fixture", "selfcheck_read_settings", "save_to_file", "create_document", "remember", "recall", "forget",
            "connect_dots", "think_deeply", "gmail_list", "gmail_open", "composio_search", "composio_connect", "composio_execute",
            "set_alarm", "set_timer", "navigate", "find_nearby", "add_calendar_event", "remind_at", "schedule_daily",
            "cancel_schedule", "list_schedules", "read_calendar", "find_contact", "read_notifications", "compose_message", "dial",
            "screen_read", "screen_tap", "screen_type", "screen_scroll", "screen_back", "screen_home", "open_app",
            "project_list", "project_brief", "project_update", "task_start", "goal_plan", "task_status", "youtube_video",
            "photos_find", "photos_albums", "photos_duplicates", "photos_move", "photos_copy", "photos_edit", "photos_trash",
            "photos_restore", "photos_describe", "photos_share", "photos_classification_preview")
    }
}
