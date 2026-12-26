package org.ecangi.agent.cleanv2.components

import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.text.AnnotatedString
import org.ecangi.agent.iaaa.cite.NumberDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class PlainCopyTest {
    @Test fun aCopiedNumberCarriesNoInvisibleMarks() {
        var copied: AnnotatedString? = null
        val phone = object : ClipboardManager {
            override fun setText(annotatedString: AnnotatedString) { copied = annotatedString }
            override fun getText(): AnnotatedString? = copied
        }
        val shown = NumberDirection.keep("رقمه +961 3 123 456")
        PlainClipboard(phone).setText(AnnotatedString(shown))
        assertEquals("رقمه +961 3 123 456", copied?.text)
        assertEquals("what was copied can be pasted", copied, PlainClipboard(phone).getText())
    }
}
