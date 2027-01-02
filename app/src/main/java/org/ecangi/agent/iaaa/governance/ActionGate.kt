package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.EnableService
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject

/**
 * One deterministic gate in front of every module tool (phone, screen, personal data, media, schedules).
 * The model never decides alone: the gate checks the owner's Stop, whether he is present, what kind of action
 * it is and whether his own words asked for it, before the tool runs. Each tool keeps its own checks as well.
 * Core tools (web, files, memory) keep their gates in ActionPolicy / the approval flow.
 */
object ActionGate {
    enum class Category {
        /** Public data only (a YouTube page, his own schedules list). */
        READ,
        /** His private data (calendar, contacts, notifications). */
        PRIVATE_READ,
        /** Opens an app pre-filled or sets something he can undo (alarm, timer, map, reminder). */
        DEVICE_REVERSIBLE,
        /** Leaves the phone toward another person (message, call): the owner presses send/call himself. */
        EXTERNAL_COMM,
        /** Acts on the screen of any app (tap, type, scroll, open). */
        DEVICE_CONTROL,
        /** Sends bounded owner input to a connector; never available in unattended runs. */
        OWNER_CONNECTOR
    }

    data class Request(val tool: String, val ownerText: String?, val ownerEarlier: String, val attended: Boolean,
        val stopped: Boolean)
    data class Decision(val allowed: Boolean, val code: String = "", val reason: String = "")

    private val CATEGORY = mapOf(
        "composio_search" to Category.OWNER_CONNECTOR, "composio_connect" to Category.OWNER_CONNECTOR,
            "composio_execute" to Category.OWNER_CONNECTOR,
        // Gmail task tools run through composio_execute: same class (owner's phone, Dec 12 2026: unclassified, so
        // refused). Remote MCP tools: owner's request only, never unattended; each call is further narrowed by its
        // colour (McpTrust).
        "mcp_servers" to Category.OWNER_CONNECTOR, "mcp_tools" to Category.OWNER_CONNECTOR,
            "mcp_read" to Category.OWNER_CONNECTOR,
        "council_ask" to Category.OWNER_CONNECTOR, "mcp_act" to Category.OWNER_CONNECTOR,
            "mcp_discover" to Category.OWNER_CONNECTOR, "mcp_add_server" to Category.OWNER_CONNECTOR,
        "tool_find" to Category.OWNER_CONNECTOR, "tool_details" to Category.OWNER_CONNECTOR,
        "gmail_list" to Category.OWNER_CONNECTOR, "gmail_open" to Category.OWNER_CONNECTOR,
            "gmail_thread" to Category.OWNER_CONNECTOR,
        // Insight Engine: the analysis only reads public pages; recording the owner's verdict needs his own words.
        "creative_insight" to Category.READ, "insight_feedback" to Category.DEVICE_REVERSIBLE,
        "advanced_reason" to Category.OWNER_CONNECTOR, "controlled_improvement" to Category.DEVICE_REVERSIBLE,
        "discovery_trial" to Category.PRIVATE_READ,
        "youtube_video" to Category.READ, "list_schedules" to Category.READ,
        "watch_list" to Category.READ, "watch_start" to Category.DEVICE_REVERSIBLE,
            "watch_stop" to Category.DEVICE_REVERSIBLE,
        "forecast_make" to Category.DEVICE_REVERSIBLE, "forecast_settle" to Category.DEVICE_REVERSIBLE,
            "forecast_list" to Category.PRIVATE_READ,
        "compare_scenarios" to Category.READ, "find_patterns" to Category.READ,
            "weigh_decision" to Category.PRIVATE_READ,
        "person_page" to Category.PRIVATE_READ, "person_page_write" to Category.DEVICE_REVERSIBLE,
            "self_review" to Category.PRIVATE_READ,
        "model_news" to Category.READ, "model_compare" to Category.READ, "model_use" to Category.DEVICE_REVERSIBLE,
        "read_calendar" to Category.PRIVATE_READ, "find_contact" to Category.PRIVATE_READ,
            "read_notifications" to Category.PRIVATE_READ,
        "set_alarm" to Category.DEVICE_REVERSIBLE, "set_timer" to Category.DEVICE_REVERSIBLE,
            "navigate" to Category.DEVICE_REVERSIBLE,
        "find_nearby" to Category.DEVICE_REVERSIBLE, "add_calendar_event" to Category.DEVICE_REVERSIBLE,
        "remind_at" to Category.DEVICE_REVERSIBLE, "schedule_daily" to Category.DEVICE_REVERSIBLE,
            "cancel_schedule" to Category.DEVICE_REVERSIBLE,
        "undo_last_action" to Category.DEVICE_REVERSIBLE,
        "compose_message" to Category.EXTERNAL_COMM, "dial" to Category.EXTERNAL_COMM,
        "screen_read" to Category.DEVICE_CONTROL, "screen_tap" to Category.DEVICE_CONTROL,
            "screen_type" to Category.DEVICE_CONTROL,
        "screen_scroll" to Category.DEVICE_CONTROL, "screen_back" to Category.DEVICE_CONTROL,
            "screen_home" to Category.DEVICE_CONTROL,
        "open_app" to Category.DEVICE_CONTROL,
        "project_list" to Category.READ, "project_brief" to Category.PRIVATE_READ,
            "project_update" to Category.DEVICE_REVERSIBLE,
        "create_document" to Category.DEVICE_REVERSIBLE, "edit_document" to Category.DEVICE_REVERSIBLE,
        "open_document" to Category.PRIVATE_READ,
        // Saving a plan changes nothing on the phone; its steps are approved one level at a time (ExecutionPolicy).
        "task_start" to Category.DEVICE_REVERSIBLE, "goal_plan" to Category.DEVICE_REVERSIBLE,
            "task_status" to Category.PRIVATE_READ,
        // Photos: reading is private; changes and sending a photo to Gemini need his own words (Android also confirms
        // move / trash / restore on its own dialog); sharing opens the share sheet, he presses send himself.
        "photos_find" to Category.PRIVATE_READ, "photos_albums" to Category.PRIVATE_READ,
            "photos_duplicates" to Category.PRIVATE_READ,
        "photos_move" to Category.DEVICE_REVERSIBLE, "photos_copy" to Category.DEVICE_REVERSIBLE,
            "photos_edit" to Category.DEVICE_REVERSIBLE,
        "photos_trash" to Category.DEVICE_REVERSIBLE, "photos_restore" to Category.DEVICE_REVERSIBLE,
            "photos_describe" to Category.EXTERNAL_COMM,
        "photos_share" to Category.EXTERNAL_COMM,
        // Overnight work: queueing research for the night changes nothing on the phone; it runs read-only later.
        "overnight_add" to Category.DEVICE_REVERSIBLE, "overnight_cancel" to Category.DEVICE_REVERSIBLE,
        "overnight_status" to Category.PRIVATE_READ, "overnight_run_now_check" to Category.PRIVATE_READ,
        "overnight_run_now" to Category.DEVICE_REVERSIBLE,
        // Commitments: reading the register is private; a decision about one is his, from his own words.
        "commitments_query" to Category.PRIVATE_READ, "commitment_decide" to Category.DEVICE_REVERSIBLE
    )

    internal val classified: Set<String> get() = CATEGORY.keys

    /** An unknown (future) tool has no category: each call waits for his yes to exactly what it will do. */
    fun categoryOf(tool: String): Category? = CATEGORY[tool]
    fun knows(tool: String): Boolean = tool in CATEGORY
    internal val tools: Set<String> get() = CATEGORY.keys

    /** Pure: may this tool call run now? */
    fun decide(r: Request): Decision {
        val c = categoryOf(r.tool) ?: return Decision(false, "PERMISSION_DENIED",
            "This tool is not classified for safe use yet, so each call needs the owner's yes.")
        return when {
            r.stopped -> Decision(false, "STOPPED_BY_OWNER", EnableService.STOPPED_NOTE)
            !r.attended && !ApprovalPolicy.runsAlone(r.tool) &&
                (r.tool == "discovery_trial" || c != Category.READ && c != Category.PRIVATE_READ) ->
                Decision(false, "PERMISSION_DENIED",
                    "Nobody is watching this run (a scheduled task): it may read, answer and do what stays inside the phone.")
            r.ownerText.isNullOrBlank() && c != Category.READ ->
                Decision(false, "PERMISSION_DENIED", "No message from the owner started this request.")
            // Owner protocol: his wording is free. Whether he is asked first is the risk tier's decision
            // (ApprovalPolicy, applied before the tool runs); a page, file or screen can never start a request here.
            else -> Decision(true)
        }
    }

    /** Strict-local mode: a tool that reaches an outside service is refused before it runs. */
    internal fun strictLocalRefusal(id: String, tool: String): org.ecangi.agent.iaaa.ToolExecutionRecord? =
        if (!StrictLocal.blocks(tool)) null
        else org.ecangi.agent.iaaa.ToolExecutionRecord(id, tool, false, StrictLocal.CODE)

    /** The executor keeps its issued ID independently of coroutine context. */
    internal fun auditAllows(context: kotlin.coroutines.CoroutineContext, boundAuditId: String?, tool: String,
                             permission: ToolPermission, stopped: Boolean): Boolean {
        val actual = context[SelfCheckBoundary.Key]?.auditId
        if (boundAuditId != null && actual != boundAuditId) return false
        if (actual != null && stopped) return false
        return SelfCheckBoundary.allowed(context, tool, permission)
    }

    /** He is present, started the request, and said yes on a card that shows every input of this call. */
    private suspend fun allowedUnclassified(tool: String, arguments: JSONObject, stopped: Boolean): Boolean {
        val ctx = kotlin.coroutines.coroutineContext
        val present = ctx[PhoneIntents.UnattendedKey] == null && !ctx[PhoneIntents.Owner]?.text.isNullOrBlank()
        return !knows(tool) && !stopped && present && ctx[org.ecangi.agent.iaaa.composio.ComposioRun]
            ?.authorization?.approved(
            org.ecangi.agent.iaaa.NativeToolCall(java.util.UUID.randomUUID().toString(), tool, arguments.toString()),
                arguments) == true
    }

    private val REFUSAL = Regex("\"code\":\"(?:PERMISSION_DENIED|STOPPED_BY_OWNER|SELFCHECK_EFFECT_BLOCKED)\"")
    /** Pure: is this tool output a gate refusal? (the module audit records it as denied) */
    fun isRefusal(output: String): Boolean = REFUSAL.containsMatchIn(output)

    /** Wraps a module tool so it cannot run without passing [decide] (the orchestrator logs the denial). */
    fun guard(tool: NativeTool): NativeTool = guard(tool, ToolPermission.FORBIDDEN)

    internal fun guard(tool: NativeTool, permission: ToolPermission): NativeTool = object : NativeTool {
        override val definition = tool.definition
        override suspend fun execute(arguments: JSONObject): String {
            val ctx = kotlin.coroutines.coroutineContext
            val owner = ctx[PhoneIntents.Owner]
            val stopped = ScreenPolicy.stopped.get()
            if (!auditAllows(ctx, null, tool.definition.name, permission, stopped))
                return ScreenPolicy.error(SelfCheckBoundary.BLOCKED, "This tool cannot execute during Self-Audit.")
            val d = decide(Request(tool.definition.name, owner?.text, owner?.earlier.orEmpty(),
                attended = ctx[PhoneIntents.UnattendedKey] == null, stopped = stopped))
            if (!d.allowed && !allowedUnclassified(tool.definition.name, arguments, stopped))
                return ScreenPolicy.error(d.code, d.reason)
            return tool.execute(arguments)
        }
    }
}
