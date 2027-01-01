package org.ecangi.agent.iaaa.governance

/**
 * Owner protocol (Dec 10 2026): Eagle is a personal agent with near-absolute powers on by default. Whether an
 * action asks first depends only on its risk tier, never on which words the owner used (no word lists decide).
 *
 * - [Tier.FREE]: runs at once (alarm, timer, reminder, files, memory, opening apps, screen work).
 * - [Tier.CONFIRM]: one light confirmation, by button or voice (calling, deleting, sharing).
 * - [Tier.STRICT]: irreversible or sent from his accounts; the card says it cannot be undone (reserved for email,
 *   account deletion, uninstalling with data).
 * - [Tier.FINANCIAL]: disabled until the owner decides otherwise; never automatic, never scheduled.
 * - Absolute bans (Dec 13 2026): a factory reset is never done by Eagle, and no approval lifts that.
 *
 * One protection stays for FREE actions that leave a lasting trace: when this request already read outside
 * content (a web page, a document, the screen of another app, notifications), the action asks first, so a page or
 * a file can never command the phone. Narrowing any capability is the owner's choice in Eagle's settings.
 */
object ApprovalPolicy {
    enum class Tier { FREE, CONFIRM, STRICT, FINANCIAL }

    /** FREE actions that ask first only after outside content was read in the same request. */
    private val FREE_GUARDED = setOf(
        "set_alarm", "set_timer", "remind_at", "schedule_daily", "cancel_schedule", "add_calendar_event", "watch_start", "watch_stop",
        "compose_message", "save_to_file", "remember", "learn_lesson", "project_update",
        "task_start", "goal_plan", "insight_feedback", "photos_move", "photos_copy", "photos_edit", "photos_restore",
        // Typing or tapping in another app after a web page or document was read: a page can never order it.
        "screen_tap", "screen_type",
        // Night research spends money while he sleeps: a page or document can never queue it unasked.
        "overnight_add",
        // Nor may it call off the work he queued for the night.
        "overnight_cancel",
        // What he asked for is not taken back because a page says so.
        "undo_last_action",
        // A message or file that was read can never close or change a commitment by itself.
        "commitment_decide"
    )

    /**
     * Owner's rule (26 Dec 2026): a document he orders needs no window, also after his file was read. It is always a
     * new file inside Eagle, replaces nothing, is sent nowhere and is shown to him as a card. A run without him still
     * asks, so it is refused there.
     */
    private val OWN_DOCUMENTS = setOf("create_document", "edit_document")

    /** FREE actions that never ask: they open or move around and change nothing lasting by themselves. */
    private val FREE_OPEN = setOf(
        "navigate", "find_nearby", "open_app", "screen_scroll", "screen_back", "screen_home"
    )

    private val CONFIRM = setOf("dial", "forget", "photos_trash", "photos_share", "overnight_run_now", "controlled_improvement", "advanced_reason")

    private val STRICT = setOf("send_email", "delete_account", "uninstall_app")

    /** Owner's absolute bans (Dec 13 2026): refused like money, with their own code; no approval lifts them. */
    private val NEVER = setOf("factory_reset")

    private val FINANCIAL = setOf("payment", "transfer_money", "purchase")

    /**
     * Tools whose output is outside content: after one of them, guarded FREE actions ask first. Reading the screen of
     * the app he asked Eagle to work in is part of that work and does not count; risky steps ask by their own tier.
     */
    val OUTSIDE_CONTENT_TOOLS = setOf(
        "web_search", "read_web_page", "read_document", "open_document", "read_saved_file", "youtube_video", "research_library",
        "read_notifications", "composio_search", "composio_connect", "composio_execute",
        "council_ask", "mcp_tools", "mcp_read", "mcp_act", "mcp_discover", "gmail_list", "gmail_open", "gmail_thread",
        "creative_insight", "advanced_reason", "discovery_trial",
        "overnight_status", "tool_find", "commitments_query"
    )

    /**
     * His own places that also carry other people's words: an invitation in his calendar, writing in a photo, what a
     * task read, a message on the screen. Quick undoable actions stay free after them; what lasts or speaks for him asks.
     */
    private val OTHERS_WORDS_TOOLS = setOf("read_calendar", "photos_describe", "task_status")
    private const val SCREEN = "screen_read"
    private val LASTING = setOf("remember", "learn_lesson", "schedule_daily", "watch_start", "watch_stop", "overnight_add", "overnight_cancel",
        "task_start", "goal_plan", "project_update", "commitment_decide")
    private val HANDS = setOf("screen_tap", "screen_type")

    /** Pure: after [read] (tools already used in this request), must [tool] ask as it would after a web page? */
    fun othersWordsMatter(tool: String, read: Set<String>): Boolean =
        tool in LASTING && (SCREEN in read || read.any { it in OTHERS_WORDS_TOOLS }) ||
            tool in HANDS && read.any { it in OTHERS_WORDS_TOOLS }

    /** null = not classified here: the tool keeps its declared permission (reads, native approvals). */
    fun tierOf(tool: String): Tier? = when (tool) {
        in FREE_GUARDED, in FREE_OPEN, in OWN_DOCUMENTS -> Tier.FREE
        in CONFIRM -> Tier.CONFIRM
        in STRICT -> Tier.STRICT
        in FINANCIAL, in NEVER -> Tier.FINANCIAL
        else -> null
    }

    /**
     * Pure: does this call ask the owner first? [outsideContentSeen] = this request already read outside content;
     * [unattended] = nobody is watching.
     */
    fun asksFirst(tool: String, outsideContentSeen: Boolean, unattended: Boolean = false): Boolean =
        when (tierOf(tool)) {
        Tier.FREE -> (outsideContentSeen || unattended) && tool in FREE_GUARDED || unattended && tool in OWN_DOCUMENTS
        Tier.CONFIRM, Tier.STRICT -> true
        Tier.FINANCIAL -> true
        null -> false
    }

    /** It opened or moved something and left nothing behind. */
    fun opensOnly(tool: String): Boolean = tool in FREE_OPEN

    /** Financial actions are switched off entirely for now. */
    fun refused(tool: String): Boolean = tierOf(tool) == Tier.FINANCIAL

    /** Whether the approval card may show a generic preview of the call's arguments. */
    fun confirmable(tool: String): Boolean = tierOf(tool).let { it == Tier.FREE || it == Tier.CONFIRM || it == Tier.STRICT }

    const val FINANCIAL_DISABLED = "FINANCIAL_ACTIONS_DISABLED"
    const val ABSOLUTE_BAN = "OWNER_ABSOLUTE_BAN"

    /** The refusal code for a [refused] tool. */
    fun refusalCode(tool: String): String = if (tool in NEVER) ABSOLUTE_BAN else FINANCIAL_DISABLED
    const val DENIED_BY_OWNER = "DENIED_BY_OWNER"
}
