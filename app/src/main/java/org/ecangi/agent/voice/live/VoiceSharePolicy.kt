package org.ecangi.agent.voice.live

/**
 * Answers built only from public sources or from harmless phone actions are spoken without asking the owner to
 * share them with Google. Anything that read his memory, mail, files, photos, notifications or screen still asks.
 */
internal object VoiceSharePolicy {
    private val PUBLIC_TOOLS = setOf(
        "web_search", "read_web_page", "youtube_video", "navigate", "find_nearby", "open_app",
        "set_alarm", "set_timer", "remind_at", "schedule_daily", "cancel_schedule"
    )

    /** [toolNames] are the tools the request used; a plain question that used none is public. */
    fun publicOnly(toolNames: List<String>, personalContextAttached: Boolean = false): Boolean = !personalContextAttached && toolNames.all { it in PUBLIC_TOOLS }
}
