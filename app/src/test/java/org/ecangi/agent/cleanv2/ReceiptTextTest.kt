package org.ecangi.agent.cleanv2

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptTextTest {
    @Test fun aCitationMarkerCannotBeSpoofed() {
        val out = ReceiptText.safe("see [1] and [12]", 100)
        assertFalse(out.contains("[1]")); assertFalse(Regex("\\[(\\d{1,2})]").containsMatchIn(out))
    }

    @Test fun directionControlsAndMarkupAreNeutralisedAndEveryLineIsSetApart() {
        val out = ReceiptText.safe("a\u202Eb `x` **y** <z>\nline two", 100)
        listOf('\u202E', '`', '*', '<').forEach { assertFalse(it.toString(), out.contains(it)) }
        assertTrue(out.lines().size == 2 && out.lines().all { it.contains("│ ") })
    }

    @Test fun theCutNeverSplitsAnEmoji() {
        val out = ReceiptText.safe("ab\uD83D\uDE00", 3)
        assertFalse(out.any { it.isHighSurrogate() })
    }
}
