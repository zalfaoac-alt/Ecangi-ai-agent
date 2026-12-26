package org.ecangi.agent.cleanv2.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import org.ecangi.agent.iaaa.cite.NumberDirection

/** The phone's clipboard, which receives words without the invisible direction marks. */
internal class PlainClipboard(private val phone: ClipboardManager) : ClipboardManager by phone {
    override fun setText(annotatedString: AnnotatedString) {
        val words = NumberDirection.bare(annotatedString.text)
        phone.setText(if (words == annotatedString.text) annotatedString else AnnotatedString(words))
    }
}

/** LNG-04: words selected in [content] are copied without those marks, so a copied number can be dialled. */
@Composable
internal fun plainCopy(content: @Composable () -> Unit) {
    val phone = LocalClipboardManager.current
    val clean = remember(phone) { PlainClipboard(phone) }
    CompositionLocalProvider(LocalClipboardManager provides clean, content = content)
}
