package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryEditTest {
    private val one = ChatSession("1", "old", emptyList(), 1L)
    private val two = ChatSession("2", "other", emptyList(), 2L)

    @Test fun aWrittenChangeIsShownAndTouchesOnlyItsChat() {
        var disk = listOf(one.copy(updatedAt = 9L), two)
        val shown = HistoryEdit.apply(listOf(one, two), "1", { it.copy(title = "new", pinned = true) }) {
            disk = it(disk) }
        assertEquals(listOf("new", "other"), shown!!.map { it.title })
        assertEquals("what is newer on the phone stays", 9L, disk.first().updatedAt)
        assertEquals("new", disk.first().title)
        assertEquals(two, disk.last())
    }

    /** CHT-04, 08, 09, 10, 18: a full or locked phone never looks like success. */
    @Test fun aFailedWriteChangesNothingOnTheScreen() {
        val edits = listOf<(ChatSession) -> ChatSession>({ it.copy(title = "x") }, { it.copy(pinned = true) },
            { it.copy(archived = true) }, { it.copy(project = "Home") })
        edits.forEach { assertNull(HistoryEdit.apply(listOf(one, two), "1", it) { error("disk full") }) }
        assertNull("a chat that is no longer on the phone",
            HistoryEdit.apply(listOf(one), "1", { it }) { it(emptyList()) })
    }

    /** Dot, 64a0d3c2: the screen held an older copy; it shows what was written, not the change made twice. */
    @Test fun anOlderScreenShowsWhatWasReallyWritten() {
        var disk = listOf(one.copy(pinned = true, title = "renamed elsewhere"))
        val shown = HistoryEdit.apply(listOf(one), "1", { it.copy(pinned = !it.pinned) }) { disk = it(disk) }!!
        assertEquals(disk.single().pinned to disk.single().title, shown.single().pinned to shown.single().title)
    }
}
