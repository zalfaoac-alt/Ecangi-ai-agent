package org.ecangi.agent.cleanv2

/** Voice output only. No answer, input, or authorization callback can be produced here. */
internal class ApprovalVoiceNotice(
    private val play: (String, () -> Unit) -> Unit,
    private val stopPlayback: () -> Unit
) {
    private var observed: String? = null
    private var playing: Long? = null
    private var sequence = 0L

    fun observe(id: String?, canSpeak: Boolean, language: String) {
        if (id != observed) {
            stopNotice()
            observed = id
            if (id != null && canSpeak) {
                val token = ++sequence
                playing = token
                play(text(language)) { if (playing == token) playing = null }
            }
        } else if (!canSpeak) {
            stopNotice()
        }
    }

    fun stopNotice() {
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
