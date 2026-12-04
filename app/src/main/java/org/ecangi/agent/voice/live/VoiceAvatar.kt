package org.ecangi.agent.voice.live

internal enum class VoiceAvatar(val label: String) {
    MISHKA("ميشكا"), LEO("ليو"), EAGLE("إيجل");
}

internal enum class AvatarChoice(val label: String) {
    AUTO("تلقائية بحسب الصوت"), MISHKA("ميشكا"), LEO("ليو");
    fun avatar(voice: String?): VoiceAvatar = when (this) {
        MISHKA -> VoiceAvatar.MISHKA
        LEO -> VoiceAvatar.LEO
        AUTO -> when (voice) {
            "Sulafat", "Vindemiatrix" -> VoiceAvatar.MISHKA
            "Charon" -> VoiceAvatar.LEO
            else -> VoiceAvatar.EAGLE
        }
    }
}

internal enum class AvatarMoment(val label: String, val animate: Boolean = false) {
    IDLE("جلسة الصوت متوقفة"), CONNECTING("جارٍ التحقق من اتصال الصوت", true),
    LISTENING("يستمع", true), WORKING("جارٍ العمل", true), LISTENING_AND_WORKING("يستمع؛ مهمة قيد العمل"),
    WAITING_RESPONSE("بانتظار الرد الصوتي"),
    APPROVAL("بانتظار مراجعة الموافقة", true), SPEAKING("يتحدث", true),
    RESULT("يستمع؛ النتيجة جاهزة"), ENDED("يستمع؛ توقفت المهمة، راجع حالتها"),
    DISCONNECTED("الاتصال الصوتي غير مؤكد"), MIC_UNAVAILABLE("الميكروفون غير متاح");

    companion object {
        fun from(active: Boolean, lost: Boolean, phase: LiveReadiness.Phase?, approval: Boolean,
                 latestTask: String?, resultReady: Boolean, workPending: Boolean): AvatarMoment {
            if (!active) return if (lost) DISCONNECTED else IDLE
            if (approval) return APPROVAL
            if (lost || phase == LiveReadiness.Phase.STREAM_UNCONFIRMED) return DISCONNECTED
            return when (phase) {
                LiveReadiness.Phase.SPEAKING -> SPEAKING
                LiveReadiness.Phase.MIC_UNAVAILABLE -> MIC_UNAVAILABLE
                LiveReadiness.Phase.EXECUTING -> WORKING
                LiveReadiness.Phase.WAITING_RESPONSE -> WAITING_RESPONSE
                LiveReadiness.Phase.LISTENING -> when {
                    workPending -> LISTENING_AND_WORKING
                    resultReady -> RESULT
                    latestTask in setOf("FAILED", "TIMED_OUT", "CANCELLED") -> ENDED
                    else -> LISTENING
                }
                else -> CONNECTING
            }
        }
    }
}
