package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MemoryRestoreCheckpointStagingTest {
    @get:Rule val temp = TemporaryFolder()
    private val backup = "synthetic backup".toByteArray()
    private fun path(name: String) = File(temp.root, name)

    @Test fun stagingWithoutCommittedCheckpointHoldsRestoreAndAutomaticReads() {
        val marker = path("progress")
        val partial = path("progress.new").apply { writeText("interrupted checkpoint") }
        for (count in listOf(4, 5)) {
            val journal = MemoryRestoreJournal(marker, count)
            assertTrue(journal.pending())
            assertEquals("held", MemoryRestoreAccess().localOr(journal::pending, "held") { "read" })
            var invoked = false
            assertThrows(SecureJson.Damaged::class.java) {
                journal.apply(backup, List(count) { { invoked = true } })
            }
            assertFalse(invoked)
            assertFalse(marker.exists())
            assertEquals("interrupted checkpoint", partial.readText())
        }
    }

    @Test fun stagedDataCannotReplaceTheLastCommittedCheckpoint() {
        val marker = path("progress")
        val journal = MemoryRestoreJournal(marker)
        assertThrows(IllegalStateException::class.java) {
            journal.apply(backup, listOf({}, { error("interrupted at second stage") }, {}, {}))
        }
        path("progress.new").writeText("uncommitted bytes")
        val resumed = mutableListOf<Int>()
        assertEquals(1, journal.nextStage(backup))
        assertTrue(journal.apply(backup, (0..3).map { i -> { resumed.add(i); Unit } }))
        assertEquals(listOf(1, 2, 3), resumed)
        assertFalse(journal.pending())
    }
}
