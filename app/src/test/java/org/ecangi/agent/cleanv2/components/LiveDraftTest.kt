package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveDraftTest {
    @Test fun shortTextIsShownWhole() = assertEquals("abc", LiveDraft.shown("abc"))

    @Test fun veryLongTextShowsItsNewestPart() {
        val shown = LiveDraft.shown("a".repeat(LiveDraft.MAX_CHARS) + "END")
        assertTrue(shown.startsWith("…"))
        assertTrue(shown.endsWith("END"))
        assertEquals(LiveDraft.MAX_CHARS + 1, shown.length)
    }
}
