package org.ecangi.agent.voice.live

/**
 * Answers built only from public sources or from harmless phone actions are spoken without asking the owner to
 * share them with Google. Anything that read his memory, mail, files, photos, notifications or screen still asks.
 */
internal object VoiceSharePolicy {
    private val PUBLIC_TOOLS = setOf(
        "web_search", "read_web_page", "youtube_video", "navigate", "find_nearby", "open_app",
        "get_time", "arithmetic", "set_alarm", "set_timer", "remind_at", "schedule_daily", "cancel_schedule"
    )

    /**
     * [toolNames] are the tools the request used. A reply that used no tool is NOT public: the model always sees
     * the owner's memory context, so only a reply backed by public tools may skip the share approval.
     */
    fun publicOnly(toolNames: List<String>): Boolean = toolNames.isNotEmpty() && toolNames.all { it in PUBLIC_TOOLS }
}
