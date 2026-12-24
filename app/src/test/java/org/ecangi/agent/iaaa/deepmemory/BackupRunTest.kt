package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

class BackupRunTest {
    @get:Rule val tmp = TemporaryFolder()
    private val code = RecoveryCode.create()
    private val ring = RecoveryKeyring(object : RecoveryKeyring.Saved {
        private var text: String? = null
        override fun read() = text
        override fun write(text: String) = true.also { this.text = text }
        override fun earlier() = null
    }) { PHONE }.also { it.set(Credential.CODE_ONE, code.toCharArray()) }
    private val ledger by lazy { BackupLedger(FakePreferences(), tmp.root, null) }
    private fun json(time: Long, text: String = "") = JSONObject().put("format", "eagle-memory").put("version", 1)
        .put("exported", time).put("facts", JSONArray())
        .put("summaries", JSONObject().put("k", JSONObject().put("covered", 1).put("text", text)))
        .put("sessions", JSONArray()).toString()
    private fun run(json: String) = BackupRun.write(ledger, checkNotNull(ring.state()), json, everywhere = true)
    private fun newest() = checkNotNull(ledger.phone.newest()).readBytes()

    @Test fun everyRunLeavesAnOpenableCopyAndADatedOneAndOnlyOutsideCopiesCountAsSaved() {
        assertFalse("a copy inside Eagle alone is not called saved", run(json(1)))
        run(json(2)); run(json(3))
        assertTrue(ledger.status(BackupTarget.PHONE).okAt > 0)
        assertNull(ledger.problem)
        val files = checkNotNull(File(tmp.root, "memory-backups").list()).toSet()
        val id = checkNotNull(ring.state()).header.id
        assertEquals(MemoryBackupSlots.names(id).toSet() + BackupHistory.name(id, LocalDate.now()), files)
        files.forEach { BackupEnvelope.open(code.toCharArray(), File(tmp.root, "memory-backups/$it").readBytes()) }
    }

    @Test fun aPlaceThatFailsIsReportedAndItsLastGoodCopyStays() {
        run(json(1))
        val good = newest()
        val dir = File(tmp.root, "memory-backups")
        val aside = File(tmp.root, "aside")
        assertTrue(dir.renameTo(aside))
        dir.writeText("not a folder any more")
        assertFalse(run(json(2)))
        assertTrue(ledger.status(BackupTarget.PHONE).failingSince > 0)
        assertTrue(dir.delete() && aside.renameTo(dir))
        assertArrayEquals(good, newest())
        run(json(3))
        assertEquals(0L, ledger.status(BackupTarget.PHONE).failingSince)
    }

    @Test fun aPlaceHoldsTheCopyOnlyIfItWasTheSamePlaceAllTheTime() {
        val good = TargetStatus(true, true, 5, 0)
        assertTrue(BackupRun.holds("a", "a", true, good))
        assertFalse("written and failed", BackupRun.holds("a", "a", false, good))
        assertFalse("chosen after the run began", BackupRun.holds(null, "b", null, TargetStatus(true, true)))
        assertFalse("changed during the run", BackupRun.holds("a", "b", true, good))
        assertTrue("left out: its last copy was good", BackupRun.holds("a", "a", null, good))
        assertFalse(BackupRun.holds("a", "a", null, TargetStatus(true, true)))
        assertFalse(BackupRun.holds("a", "a", null, good.copy(failingSince = 6)))
    }

    @Test fun onlyACopyOfTheLastHourLetsTheCloudWait() {
        val hour = 3_600_000L
        val now = 1_000 * hour
        fun recent(okAt: Long, failing: Long = 0) = BackupRun.recent(TargetStatus(true, true, okAt, failing), now)
        assertTrue(recent(now - hour / 2))
        assertFalse(recent(now - 2 * hour))
        assertFalse("written while the clock was ahead", recent(now + 400 * hour))
        assertFalse("the last attempt failed", recent(now - hour / 2, failing = now))
    }

    @Test fun aMemoryTooLargeForOneFileIsSaidAndNothingIsReplaced() {
        run(json(1))
        val good = newest()
        assertFalse(run(json(2, "x".repeat(MemoryBackupSlots.MAX_BYTES))))
        assertEquals(BackupProblem.TOO_LARGE, ledger.problem)
        assertArrayEquals(good, newest())
    }

    /** AL-01-R2: the places are written, and still nothing is called saved until the end says it is complete. */
    @Test fun aCopyThatIsNotCompleteAtTheEndIsNeverRecordedAsSaved() {
        run(json(1))
        val okAt = ledger.status(BackupTarget.PHONE).okAt
        Thread.sleep(5)
        assertFalse(BackupRun.write(ledger, checkNotNull(ring.state()), json(2), everywhere = true) { false })
        assertEquals(BackupProblem.NOT_COMPLETE, ledger.problem)
        assertEquals(okAt, ledger.status(BackupTarget.PHONE).okAt)
        var recordedInside = false
        BackupRun.write(ledger, checkNotNull(ring.state()), json(3), everywhere = true) { record ->
            assertEquals("not before", okAt, ledger.status(BackupTarget.PHONE).okAt)
            record()
            recordedInside = ledger.status(BackupTarget.PHONE).okAt > okAt
            true
        }
        assertTrue(recordedInside)
        assertNull(ledger.problem)
    }

    /** AL-MEM-03: a backup that could not even start used to leave no trace. */
    @Test fun aBackupThatCannotStartIsRecordedAndStopPassesThrough() = runBlocking {
        assertFalse(BackupRun.reported(ledger) { error("notes unreadable") })
        assertEquals(BackupProblem.MEMORY_UNREADABLE, ledger.problem)
        assertTrue(runCatching { BackupRun.reported(ledger) { throw CancellationException("stop") } }
            .exceptionOrNull() is CancellationException)
    }

    private companion object { val PHONE = KeyWrap.newKey() }
}
