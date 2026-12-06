package org.ecangi.agent.cleanv2

/** Voice output only. No answer, input, or authorization callback can be produced here. */
internal class ApprovalVoiceNotice(
    private val play: (String, onStarted: () -> Unit, onFinished: () -> Unit) -> Unit,
    private val stopPlayback: () -> Unit
) {
    private enum class Cue { WAITING, ANNOUNCED, SUPPRESSED, FINISHED_UNHEARD }

    private var observed: String? = null
    private var cue = Cue.WAITING
    private var playing: Long? = null
    private var sequence = 0L

    /** canSpeak excludes intentional mute/inactive conversation; the microphone is a separate temporary hold. */
    fun observe(id: String?, canSpeak: Boolean, language: String, microphoneBusy: Boolean = false) {
        if (id != observed) {
            cancelPlayback()
            observed = id
            cue = Cue.WAITING
        }
        if (id == null) return
        if (!canSpeak) {
            stopNotice()
            return
        }
        if (microphoneBusy) {
            // If playback had not actually started, the same live request can be announced once it is quiet.
            cancelPlayback()
            return
        }
        if (cue != Cue.WAITING || playing != null) return
        val token = ++sequence
        playing = token
        play(text(language), {
            if (playing == token) cue = Cue.ANNOUNCED
        }, {
            if (playing == token) {
                playing = null
                if (cue == Cue.WAITING) cue = Cue.FINISHED_UNHEARD
            }
        })
    }

    fun stopNotice() {
        cue = Cue.SUPPRESSED
        cancelPlayback()
    }

    private fun cancelPlayback() {
        if (playing == null) return
        playing = null
        stopPlayback()
    }

    private fun text(language: String) = when (language) {
        "ar" -> "هذا الإجراء ينتظر موافقتك. افتح إيجل واضغط زر الموافقة أو الرفض."
        "fr" -> "Cette action attend votre accord. Ouvrez Eagle et choisissez approuver ou refuser."
        else -> "This action needs your approval. Open Eagle and choose approve or deny."
    }
}
