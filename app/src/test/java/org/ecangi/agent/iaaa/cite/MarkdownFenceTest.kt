package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownFenceTest {
    @Test fun onlyACompatibleBareClosingFenceEndsTheBlock() {
        for (marker in listOf('`', '~')) {
            val initial = MarkdownFence.open(marker.toString().repeat(4) + " kotlin")!!
            assertEquals("kotlin", initial.language)
            assertFalse(initial.closes(marker.toString().repeat(3)))
            assertFalse(initial.closes(marker.toString().repeat(4) + " literal"))
            assertFalse(initial.closes(if (marker == '`') "~~~~" else "````"))
            assertTrue(initial.closes("  " + marker.toString().repeat(5) + " "))
            assertEquals(initial, MarkdownFence.advance(initial, "a | b"))
            assertNull(MarkdownFence.advance(initial, marker.toString().repeat(4)))
        }
        assertNull(MarkdownFence.open("ordinary text"))
        assertNull(MarkdownFence.open("~~not a fence"))
    }
}
