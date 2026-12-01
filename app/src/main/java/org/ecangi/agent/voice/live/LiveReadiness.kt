package org.ecangi.agent.voice.live

/** Derived from microphone writes and transport/playback state, not Activity visibility. */
internal class LiveReadiness {
    @Volatile private var lastSend = -1L
    @Volatile private var silenced = false
    @Volatile private var busy = false
    @Volatile private var awaiting = false

    fun microphoneSent(now: Long) { lastSend = now }
    fun microphoneSilenced(value: Boolean) { silenced = value; if (value) lastSend = -1L }
    fun toolBusy(value: Boolean) { if (value) awaiting = true; busy = value }
    fun turnComplete() { awaiting = false }

    fun phase(now: Long, playing: Boolean): Phase = when {
        silenced -> Phase.MIC_UNAVAILABLE
        busy -> Phase.EXECUTING
        playing -> Phase.SPEAKING
        awaiting -> Phase.WAITING_RESPONSE
        lastSend < 0L -> Phase.STARTING
        now - lastSend > 2500L -> Phase.STREAM_UNCONFIRMED
        else -> Phase.LISTENING
    }

    enum class Phase(val label: String) {
        STARTING("متصل — جارٍ التحقق من الميكروفون"),
        LISTENING("يستمع — يمكنك التحدث"),
        EXECUTING("جارٍ تأكيد الطلب وتسليمه — الاستماع مؤجل مؤقتاً"),
        SPEAKING("يتحدث — انتظر انتهاء الرد"),
        WAITING_RESPONSE("بانتظار الرد الصوتي"),
        MIC_UNAVAILABLE("الميكروفون غير متاح مؤقتاً"),
        STREAM_UNCONFIRMED("إرسال الصوت غير مؤكد — تحقق من الاتصال")
    }
}
