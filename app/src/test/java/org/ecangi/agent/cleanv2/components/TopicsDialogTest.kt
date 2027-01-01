package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.deepmemory.ThreadLedger.*
import org.junit.Assert.*
import org.junit.Test

class TopicsDialogTest {
    @Test fun aLineSaysItsChatOrThatHeWroteIt() {
        val line = Line("l", Kind.DECISION, "x", "c1", 1000, 2000)
        assertTrue(topicSource(line, mapOf("c1" to "Flat")).startsWith("From “Flat”"))
        assertTrue(topicSource(line, emptyMap()).contains("deleted chat"))
        assertTrue(topicSource(line.copy(chat = ""), emptyMap()).startsWith("Written here"))
        assertEquals(Kind.entries.size, Kind.entries.map(::topicKind).toSet().size)
    }
}
