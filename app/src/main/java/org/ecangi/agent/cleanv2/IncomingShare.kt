package org.ecangi.agent.cleanv2

import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * "Share → Eagle" from any app: a picture or file becomes the attachment, text or a link goes into the
 * message box. Nothing is sent until the owner presses Send.
 */
object IncomingShare {
    data class Share(val text: String?, val files: List<Uri>)

    private val pending = MutableStateFlow<Share?>(null)
    val shares: StateFlow<Share?> get() = pending

    /** Pure part: which kinds of share Eagle takes. */
    fun accepts(action: String?, text: String?, hasFile: Boolean): Boolean =
        (action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE) && (hasFile || !text.isNullOrBlank())

    fun accept(intent: Intent?) {
        intent ?: return
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val files = files(intent)
        if (accepts(intent.action, text, files.isNotEmpty()))
            pending.value = Share(text?.trim()?.takeIf { it.isNotEmpty() }, files)
    }

    /** One file or many, whichever way the other app put them in. Anything that is not an address is left out. */
    @Suppress("DEPRECATION")
    private fun files(intent: Intent): List<Uri> {
        val many = runCatching { intent.getParcelableArrayListExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) }.getOrNull()
        val one = runCatching { intent.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) }.getOrNull()
        return (many.orEmpty() + one).filterIsInstance<Uri>().distinct()
    }

    fun taken() { pending.value = null }
}
