package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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

    private fun firstRecord(): String = path("other").let { marker ->
        runCatching { MemoryRestoreJournal(marker, 6, baselined = true).apply(backup, List(6) { { error("stop") } }) }
        marker.readText().also { marker.delete() }
    }

    /** Dot FOURTH-01: the power went between the first record and its place; the same backup goes on, whole. */
    @Test fun aRestoreThatStoppedBeforeItsFirstRecordStartsAgain() {
        val whole = firstRecord()
        for (written in listOf(whole, whole.take(20), "")) {
            val marker = path("progress")
            val staged = path("progress.new").apply { writeText(written) }
            assertTrue("held until he chooses the backup", MemoryRestoreJournal(marker, 6, true).pending())
            if (written == whole) assertThrows("another backup", SecureJson.Damaged::class.java) {
                MemoryRestoreJournal(marker, 6, true).nextStage("another backup".toByteArray()) }
            assertEquals(written, staged.readText())
            val ran = mutableListOf<Int>()
            val journal = MemoryRestoreJournal(marker, 6, true)
            assertEquals(0, journal.nextStage(backup))
            journal.apply(backup, (0..5).map { i -> { assertTrue("the record is in place first", marker.exists());
                ran += i } })
            assertEquals((0..5).toList(), ran)
            assertFalse(journal.pending())
        }
    }

    @Test fun aLaterRecordAloneIsStillRefused() {
        path("progress.new").writeText(firstRecord().dropLast(1) + "3")
        val journal = MemoryRestoreJournal(path("progress"), 6, true)
        assertFalse(journal.neverStarted(backup))
        assertThrows(SecureJson.Damaged::class.java) { journal.nextStage(backup) }
    }

    @Test fun commitCannotEraseAnIncompleteRestoreAcrossAllStageCountsAndPositions() {
        for (count in 4..6) for (stopAt in 0 until count) {
            val marker = path("progress-$count-$stopAt")
            val journal = MemoryRestoreJournal(marker, count)
            assertThrows(IllegalStateException::class.java) {
                journal.apply(backup, List(count) { i -> { if (i == stopAt) error("synthetic interruption") } })
            }
            assertEquals(stopAt, journal.nextStage(backup))
            assertTrue(runCatching { journal.commit() }.isFailure)
            assertTrue(journal.pending())
            assertEquals(stopAt, journal.nextStage(backup))
        }
    }

}
