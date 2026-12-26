package org.ecangi.agent.iaaa.governance

/**
 * The one place that says whether a tool's result can hold the owner's private material. Only tools known to return
 * public data, or nothing but a receipt of what was just asked, are listed; everything else, a future tool included,
 * counts as private until it is looked at here.
 */
object ResultPrivacy {
    private val NOT_PRIVATE = setOf(
        // public data and pure computation
        "get_time", "arithmetic", "web_search", "read_web_page", "youtube_video", "think_deeply",
        // receipts of an action the owner just asked for
        "set_alarm", "set_timer", "navigate", "find_nearby", "add_calendar_event", "remind_at", "schedule_daily",
        "cancel_schedule", "undo_last_action", "compose_message", "dial", "save_to_file", "create_document", "edit_document",
        "remember", "learn_lesson",
        "insight_feedback", "overnight_add", "overnight_cancel", "overnight_run_now",
        "photos_move", "photos_copy", "photos_edit", "photos_trash", "photos_restore", "photos_share",
        // outside connectors: their results are outside content, followed by their own rules in RunPolicy
        "composio_search", "composio_connect", "composio_execute", "mcp_servers", "mcp_tools", "mcp_read", "mcp_act",
        "mcp_discover", "mcp_add_server", "council_ask", "tool_find", "tool_details"
    )

    fun mayHoldPrivate(tool: String): Boolean = tool !in NOT_PRIVATE
}
