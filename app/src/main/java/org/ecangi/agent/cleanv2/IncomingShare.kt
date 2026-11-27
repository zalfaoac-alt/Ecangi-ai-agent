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
    data class Share(val text: String?, val file: Uri?)

    private val pending = MutableStateFlow<Share?>(null)
    val shares: StateFlow<Share?> get() = pending

    /** Pure part: which kinds of share Eagle takes. */
    fun accepts(action: String?, text: String?, hasFile: Boolean): Boolean =
        action == Intent.ACTION_SEND && (hasFile || !text.isNullOrBlank())

    fun accept(intent: Intent?) {
        intent ?: return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        @Suppress("DEPRECATION")
        val file = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if (accepts(intent.action, text, file != null)) pending.value = Share(text?.trim(), file)
    }

    fun taken() { pending.value = null }
}
