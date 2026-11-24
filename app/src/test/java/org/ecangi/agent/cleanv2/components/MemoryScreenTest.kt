package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryScreenTest {
    @Test fun titleShowsTheCountOfTheVisibleList() {
        assertEquals("Memory (3)", memoryTitle(MemoryView.ENTRIES, 3, 1))
        assertEquals("Trash (1)", memoryTitle(MemoryView.TRASH, 3, 1))
    }
}
