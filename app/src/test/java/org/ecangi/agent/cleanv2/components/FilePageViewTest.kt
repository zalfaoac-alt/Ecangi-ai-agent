package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class FilePageViewTest {
    @Test fun foundWordsAreMarkedWhateverTheirArabicMarks() {
        val text = "دفعتُ الفاتورةَ الأولى ثم فاتوره ثانية"
        assertEquals(listOf("الفاتورةَ", "فاتوره"), PageLook.marks(text, "فاتورة").map { text.substring(it) })
        assertEquals(listOf("الفاتورةَ الأولى"), PageLook.marks(text, "فاتورة الاولى").map { text.substring(it) })
        assertEquals(emptyList<IntRange>(), PageLook.marks(text, "  "))
    }

    @Test fun columnsAreAsWideAsTheirWordsWithinLimits() =
        assertEquals(listOf(56, 110, 260), PageLook.columnWidths(listOf(listOf("a", "x".repeat(10)), listOf("", "", "y".repeat(90)))))
}
