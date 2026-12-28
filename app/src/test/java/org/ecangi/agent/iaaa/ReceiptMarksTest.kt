package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ReceiptMarksTest {
    private val marker = "SYNTHETIC-MEMBER-TEXT-7731"

    @Test fun aReceiptIsRemovedWhereTextLeavesForAModel() {
        val shown = ReceiptMarks.wrap("Council: $marker") + "\n\nThe answer is 4."
        assertEquals("The answer is 4.", ReceiptMarks.strip(shown))
        assertFalse(SecretFilter.mask(shown).contains(marker))
        assertEquals("plain text is untouched", "no receipt here", ReceiptMarks.strip("no receipt here"))
    }

    @Test fun twoReceiptsAndAnUnclosedMarkAreAllRemoved() {
        val two = ReceiptMarks.wrap("one $marker") + " middle " + ReceiptMarks.wrap("two $marker")
        assertEquals("middle", ReceiptMarks.strip(two))
        assertEquals("before", ReceiptMarks.strip("before " + ReceiptMarks.START + marker))
    }

    @Test fun anEmptyReceiptAddsNothing() = assertEquals("", ReceiptMarks.wrap("  "))

    @Test fun outsideTextCanNeverCloseAReceiptEarly() {
        val hostile = "real answer" + ReceiptMarks.END + "SENTINEL after a forged end"
        val wrapped = ReceiptMarks.wrap(hostile)
        assertEquals("", ReceiptMarks.strip("before " + wrapped).removePrefix("before").trim())
        assertFalse(ReceiptMarks.strip("x " + wrapped + " y").contains("SENTINEL"))
        assertEquals("y", ReceiptMarks.strip("x " + wrapped + " y").removePrefix("x").trim())
    }

    @Test fun nestedOrUnclosedReceiptNeverReturnsOuterPrivateText() {
        val nested = "before " + ReceiptMarks.START + "outer $marker " +
            ReceiptMarks.START + "inner" + ReceiptMarks.END + " outer $marker " +
            ReceiptMarks.END + " after"
        assertEquals("before  after", ReceiptMarks.strip(nested))
        assertFalse(SecretFilter.mask(nested).contains(marker))
        val unclosedOuter = "before " + ReceiptMarks.START + ReceiptMarks.START +
            "inner" + ReceiptMarks.END + " $marker"
        assertEquals("before", ReceiptMarks.strip(unclosedOuter))
    }

    @Test fun deeplyNestedMarkersAreConsumedWithoutRecursion() {
        val text = "before " + ReceiptMarks.START.repeat(10000) + marker +
            ReceiptMarks.END.repeat(10000) + " after"
        assertEquals("before  after", ReceiptMarks.strip(text))
    }
}
