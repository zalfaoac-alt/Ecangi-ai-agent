package org.ecangi.agent.cleanv2.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import org.ecangi.agent.iaaa.cite.NumberDirection

/** LNG-04: words selected in [content] are copied without the invisible direction marks, so a copied number can be dialled. */
@Composable
internal fun plainCopy(content: @Composable () -> Unit) {
    val phone = LocalClipboardManager.current
    val clean = remember(phone) {
        object : ClipboardManager by phone {
            override fun setText(annotatedString: AnnotatedString) {
                val words = NumberDirection.bare(annotatedString.text)
                phone.setText(if (words == annotatedString.text) annotatedString else AnnotatedString(words))
            }
        }
    }
    CompositionLocalProvider(LocalClipboardManager provides clean, content = content)
}
