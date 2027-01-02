package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Local failure evidence for tool attempts, including Eagle policy refusals. Never store tool arguments, receipt
 * strings or user examples.
 */
internal class ToolFailureHistory(private val file: File) {
    data class Group(val action: Action, val code: Code, val build: String, val first: Long, val last: Long,
        val count: Int)

    enum class Action(val title: String) {
        SEARCH("Search the web"), WEB_PAGE("Read a web page"), READ_FILE("Read a saved file"),
        READ_DOCUMENT("Read a document"), WRITE_FILE("Save a file"), DOCUMENT("Create a document"),
        CALCULATE("Calculate"), GMAIL_LIST("List Gmail messages"), GMAIL_OPEN("Open a Gmail message"),
        CONNECTOR("Run a connected app action"), CALENDAR("Read calendar"), CONTACT("Find a contact"),
        DRAFT_MESSAGE("Prepare a message"), OPEN_APP("Open an app"), CALL("Open the dialer"),
        SCREEN("Use the screen"), PHOTOS("Use photos"), SCHEDULE("Use reminders or alarms"),
        MEMORY("Use saved memory"), PROJECT("Use projects"), OTHER("Run a tool");
        companion object {
            fun of(tool: String): Action = when (tool) {
                "web_search" -> SEARCH; "read_web_page" -> WEB_PAGE; "read_saved_file" -> READ_FILE
                "read_document", "open_document" -> READ_DOCUMENT
                "save_to_file" -> WRITE_FILE; "create_document", "edit_document" -> DOCUMENT
                "arithmetic" -> CALCULATE; "gmail_list" -> GMAIL_LIST; "gmail_open" -> GMAIL_OPEN
                "composio_execute" -> CONNECTOR; "read_calendar" -> CALENDAR; "find_contact" -> CONTACT
                "compose_message" -> DRAFT_MESSAGE; "dial" -> CALL; "open_app" -> OPEN_APP
                "screen_read", "screen_tap", "screen_type", "screen_scroll", "screen_back", "screen_home" -> SCREEN
                "photos_find", "photos_albums", "photos_move", "photos_copy", "photos_edit", "photos_trash",
                "photos_restore", "photos_describe", "photos_share" -> PHOTOS
                "remind_at", "schedule_daily", "cancel_schedule", "watch_start", "watch_stop", "watch_list",
                    "set_alarm", "set_timer",
                "forecast_make", "forecast_list", "forecast_settle" -> SCHEDULE
                "remember", "forget", "recall", "research_library", "use_skill", "person_page", "person_page_write" ->
                    MEMORY
                "project_list", "project_brief", "project_update" -> PROJECT
                else -> OTHER
            }
        }
    }

    enum class Code(val reason: String, val blocked: Boolean = false) {
        TIMEOUT("The tool did not respond in time."),
        NETWORK_UNAVAILABLE("The tool could not reach its service."),
        RATE_LIMIT("The service temporarily limited requests."),
        AUTHENTICATION_REQUIRED("The connected service could not verify its credentials."),
        CONFLICT("The operation conflicts with the current state."),
        UNSUPPORTED("The tool does not support this operation."),
        WEB_ACCESS_DENIED("The website refused access."),
        REMOTE_ERROR("The service returned a server error."),
        NOT_FOUND("The requested item could not be found."),
        DEVICE_PERMISSION_REQUIRED("Android refused a permission needed by the tool."),
        INVALID_INPUT("The tool rejected one or more inputs."),
        STORAGE_ERROR("The tool could not read or write local data."),
        ALARM_REGISTRATION_FAILED("Android did not register the alarm."),
        WHATSAPP_NOT_INSTALLED("WhatsApp is not available on this phone."),
        PERMISSION_DENIED("Eagle refused the tool under its authorization policy.", blocked = true),
        UNKNOWN_TOOL("The requested tool is not registered.", blocked = true),
        MODULE_DISABLED("The tool is no longer available from its module.", blocked = true),
        RECEIPT_INVALID("Eagle could not accept the tool's result receipt.", blocked = true),
        POLICY_REFUSAL("Eagle refused the request under an execution safeguard.", blocked = true),
        OUTCOME_UNKNOWN("The tool may have acted, but its outcome was not established."),
        TOOL_FAILED("The dispatched tool reported a failure.");

        companion object {
            private val excluded = setOf("APPROVAL_DENIED", "DENIED_BY_OWNER", "STOPPED_BY_OWNER", "CANCELLED",
                "SCREEN_CONTROL_OFF")
            private val policy = setOf("FORBIDDEN", "APPROVAL_REQUIRED_OR_DENIED", "APPROVAL_REQUIRED",
                "FINANCIAL_ACTIONS_DISABLED", "BUDGET_REACHED", "OUTSIDE_EVIDENCE_SCOPE", "OWNER_WANTS_A_PLAN_ONLY",
                "APPROVAL_PREVIEW_TOO_LARGE",
                "DUPLICATE_READ_CALL", "URL_NOT_FROM_SEARCH_OR_USER_DENIED", "NO_EXTERNAL_EXECUTION",
                    "PENDING_OWNER_APPROVAL",
                "OWNER_ABSOLUTE_BAN")
            private val uncertain = setOf("OUTCOME_UNKNOWN", "OUTCOME_UNKNOWN_NO_RETRY",
                "OUTCOME_UNKNOWN_DO_NOT_REPEAT",
                "TAP_PREVIOUS_OUTCOME_UNVERIFIED", "TAP_OUTCOME_UNVERIFIED")

            fun of(output: String): Code? {
                val receipt = if (output.length <= 128_000) runCatching { JSONObject(output) }.getOrNull() else null
                val explicit = (receipt?.optJSONObject("error")?.opt("code") as? String)
                    ?: (receipt?.opt("failureReason") as? String) ?: (receipt?.opt("code") as? String)
                    ?: output.substringBefore(':').take(70)
                if (explicit in excluded) return null
                // What was sent and never answered for certain stays so, whatever error came with it.
                if (receipt?.opt("result_type") in uncertain) return OUTCOME_UNKNOWN
                when (explicit) {
                    "PERMISSION_DENIED" -> return PERMISSION_DENIED
                    "UNKNOWN_TOOL" -> return UNKNOWN_TOOL
                    "MODULE_DISABLED" -> return MODULE_DISABLED
                    "RECEIPT_INVALID" -> return RECEIPT_INVALID
                    in policy -> return POLICY_REFUSAL
                    in uncertain -> return OUTCOME_UNKNOWN
                }
                val http = receipt?.opt("httpCode") as? Number
                return when {
                    http?.toInt() == 429 -> RATE_LIMIT
                    http?.toInt() in setOf(408, 504) -> TIMEOUT
                    http?.toInt() in setOf(401, 403) -> WEB_ACCESS_DENIED
                    http?.toInt() in 500..599 -> REMOTE_ERROR
                    http?.toInt() == 404 -> NOT_FOUND
                    else -> when (explicit) {
                        "TIMEOUT", "READ_TIMEOUT", "SocketTimeoutException", "TimeoutException" -> TIMEOUT
                        "NO_NETWORK", "NETWORK", "NETWORK_UNAVAILABLE", "UnknownHostException", "ConnectException" ->
                            NETWORK_UNAVAILABLE
                        "AUTH", "AUTHENTICATION_REQUIRED", "CONNECTION_EXPIRED", "CONNECTION_REVOKED" ->
                            AUTHENTICATION_REQUIRED
                        "PROVIDER", "UNAVAILABLE" -> REMOTE_ERROR
                        "CONFLICT" -> CONFLICT
                        "UNSUPPORTED" -> UNSUPPORTED
                        "RATE_LIMIT", "RATE_LIMITED" -> RATE_LIMIT
                        "NOT_FOUND", "FILE_NOT_FOUND" -> NOT_FOUND
                        "DEVICE_PERMISSION_REQUIRED", "ANDROID_PERMISSION_DENIED" -> DEVICE_PERMISSION_REQUIRED
                        "INVALID_ARGUMENT", "INVALID_ARGUMENT_JSON", "INVALID_INPUT" -> INVALID_INPUT
                        "STORAGE_ERROR", "ENOSPC", "WRITE_FAILED", "FileNotFoundException", "IOException" ->
                            STORAGE_ERROR
                        "ALARM_REGISTRATION_FAILED" -> ALARM_REGISTRATION_FAILED
                        "WHATSAPP_NOT_INSTALLED" -> WHATSAPP_NOT_INSTALLED
                        "TOOL_FAILED" -> when (output.substringAfter(':').substringBefore(':').trim()) {
                            "SocketTimeoutException", "TimeoutException" -> TIMEOUT
                            "UnknownHostException", "ConnectException" -> NETWORK_UNAVAILABLE
                            "IOException", "FileNotFoundException" -> STORAGE_ERROR
                            else -> TOOL_FAILED
                        }
                        else -> if (receipt == null && explicit !in setOf("ERROR", "FAILURE")) RECEIPT_INVALID else
                            TOOL_FAILED
                    }
                }
            }
        }
    }

    companion object {
        const val GROUP_MS = 10 * 60_000L
        const val MAX_GROUPS = 500
        private val lock = Any()
        private val buildId = Regex("[A-Za-z0-9.+_-]{1,40}@(local|[0-9a-f]{7,40})#[0-9]{1,10}")
        fun safeBuild(label: String): String = label.takeIf(buildId::matches) ?: "unknown"
    }

    fun all(): List<Group> = synchronized(lock) {
        if (!file.exists()) return@synchronized emptyList()
        check(file.isFile && file.length() in 1..512_000)
        val source = SecureJson.decode(file.readBytes())
        val rows = JSONObject(source).getJSONArray("groups")
        check(rows.length() <= MAX_GROUPS)
        List(rows.length()) { n ->
            val row = rows.getJSONObject(n)
            Group(Action.valueOf(row.getString("action")), Code.valueOf(row.getString("code")),
                safeBuild(row.getString("build")), row.getLong("first"), row.getLong("last"), row.getInt("count"))
        }.sortedByDescending { it.last }
    }

    fun record(tool: String, output: String, build: String, at: Long) = synchronized(lock) {
        val code = Code.of(output) ?: return@synchronized
        val action = Action.of(tool)
        val identity = safeBuild(build)
        val rows = all().toMutableList()
        val matching = rows.indexOfFirst { it.action == action && it.code == code && it.build == identity &&
            at - it.first in 0 until GROUP_MS }
        if (matching >= 0) {
            val row = rows.removeAt(matching)
            rows += row.copy(last = maxOf(at, row.last), count = (row.count.toLong() + 1)
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        } else rows += Group(action, code, identity, at, at, 1)
        val entries = JSONArray(rows.sortedByDescending { it.last }.take(MAX_GROUPS).map {
            JSONObject().put("action", it.action.name).put("code", it.code.name).put("build", it.build)
                .put("first", it.first).put("last", it.last).put("count", it.count)
        })
        SecureJson.write(file, JSONObject().put("groups", entries).toString())
    }
}
