package org.ecangi.agent.voice.live

/** The one-line state Eagle shows on the voice screen: what it is doing right now. Pure, so it is tested. */
internal object VoiceIndicator {
    fun label(active: Boolean, taskSummary: String, pendingApproval: Boolean): String = when {
        !active -> "متوقف"
        pendingApproval || taskSummary.contains("تنتظر") -> "بانتظار موافقتك"
        taskSummary.contains("قيد التنفيذ") -> "يعمل على مهمتك"
        else -> "يستمع"
    }
}
