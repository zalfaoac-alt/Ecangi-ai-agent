package org.ecangi.agent

import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.*
import org.junit.Test

class ChatMessageTextTest {
    @Test fun rendersArabicBoldWithoutMarkers() {
        val result = renderBoldMarkdown("اذهب إلى **المطبخ** الآن")
        assertEquals("اذهب إلى المطبخ الآن", result.text)
        assertEquals(1, result.spanStyles.size)
        assertEquals(FontWeight.Bold, result.spanStyles[0].item.fontWeight)
        assertEquals("المطبخ", result.text.substring(result.spanStyles[0].start, result.spanStyles[0].end))
    }
    @Test fun preservesUnmatchedMarkers() {
        assertEquals("text **unfinished", renderBoldMarkdown("text **unfinished").text)
    }
    @Test fun preservesPlainText() {
        assertEquals("نص عادي", renderBoldMarkdown("نص عادي").text)
    }
}
