package org.ecangi.agent.iaaa.governance

/**
 * The one place that says whether a tool's result can hold the owner's private material. Only tools known to return
 * public data, or nothing but a receipt of what was just asked, are listed; everything else, a future tool included,
 * counts as private until it is looked at here.
 */
object ResultPrivacy {
    private val NOT_PRIVATE = setOf(
        // public data and pure computation
        "get_time", "arithmetic", "web_search", "read_web_page", "youtube_video", "think_deeply", "understand_request",
        // receipts of an action the owner just asked for
        "set_alarm", "set_timer", "navigate", "find_nearby", "add_calendar_event", "remind_at", "schedule_daily",
            "watch_start", "watch_stop",
        "cancel_schedule", "undo_last_action", "compose_message", "dial", "save_to_file", "create_document",
            "edit_document",
        "remember", "learn_lesson",
        // general steps without names or figures, and public facts about a link
        "use_skill", "check_link", "compare_scenarios", "find_patterns", "model_news", "model_compare",
        "insight_feedback", "overnight_add", "overnight_cancel", "overnight_run_now",
        "photos_move", "photos_copy", "photos_edit", "photos_trash", "photos_restore", "photos_share",
        // what a connector offers, not what it holds; the content of a connected app or server (composio_execute,
        // mcp_read, mcp_act) is his private material and is not listed here
        "composio_search", "composio_connect", "mcp_servers", "mcp_tools", "mcp_discover", "mcp_add_server",
            "council_ask", "tool_find", "tool_details"
    )

    fun mayHoldPrivate(tool: String): Boolean = tool !in NOT_PRIVATE
}
