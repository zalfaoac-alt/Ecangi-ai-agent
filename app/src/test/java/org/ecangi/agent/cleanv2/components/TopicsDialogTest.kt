package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.deepmemory.ThreadLedger.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicsDialogTest {
    @Test fun aLineSaysItsChatOrThatHeWroteIt() {
        val line = Line("l", Kind.DECISION, "x", "c1", 1000, 2000)
        assertTrue(topicSource(line, mapOf("c1" to "Flat")).startsWith("From “Flat”"))
        assertTrue(topicSource(line, emptyMap()).contains("deleted chat"))
        assertTrue(topicSource(line.copy(chat = ""), emptyMap()).startsWith("Written here"))
        assertEquals(Kind.entries.size, Kind.entries.map(::topicKind).toSet().size)
    }

    /** Dot M34. */
    @Test fun theDateIsThatOfTheLatestEdit() {
        val day = 86_400_000L
        val line = Line("l", Kind.DECISION, "x", "", 40 * day, 2 * day)
        assertEquals(topicSource(line.copy(message = 40 * day), emptyMap()), topicSource(line, emptyMap()))
        assertNotEquals(topicSource(line.copy(at = 2 * day, message = 2 * day), emptyMap()),
            topicSource(line, emptyMap()))
    }
}
