package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BackupLedgerTest {
    private val ledger = BackupLedger(FakePreferences(), File("unused"), null)

    @Test fun aFailureKeepsItsFirstMomentAndTheLastGoodCopyUntilItWorksAgain() {
        ledger.record(BackupTarget.PHONE, true, 10)
        ledger.record(BackupTarget.PHONE, false, 20)
        ledger.record(BackupTarget.PHONE, false, 30)
        assertEquals(TargetStatus(true, false, 10, 20), ledger.status(BackupTarget.PHONE))
        ledger.record(BackupTarget.PHONE, true, 40)
        assertEquals(TargetStatus(true, false, 40, 0), ledger.status(BackupTarget.PHONE))
        assertEquals(TargetStatus(false, false), ledger.status(BackupTarget.CLOUD))
    }

    @Test fun aResultForThePlaceBeforeSaysNothingAboutTheNewOne() {
        val prefs = FakePreferences()
        val ledger = BackupLedger(prefs, File("unused"), null)
        fun place(name: String) = prefs.edit().putString("backup_tree", name).commit()
        place("content://a")
        val before = ledger.choice(BackupTarget.FOLDER)
        place("content://b")
        ledger.record(BackupTarget.FOLDER, true, 10, before)
        assertEquals(0L, prefs.getLong("ok_FOLDER", 0))
        ledger.record(BackupTarget.FOLDER, true, 20)
        assertEquals(20L, prefs.getLong("ok_FOLDER", 0))
        ledger.day(BackupTarget.FOLDER, "today", before)
        assertNull("the new place has no dated copy yet", ledger.day(BackupTarget.FOLDER))
        ledger.day(BackupTarget.FOLDER, "today", ledger.choice(BackupTarget.FOLDER))
        assertEquals("today", ledger.day(BackupTarget.FOLDER))
    }

    /** A4-B (Dot's audit): away and back to the same place is a new choice. */
    @Test fun theSamePlaceChosenAgainIsANewChoice() {
        val prefs = FakePreferences()
        val ledger = BackupLedger(prefs, File("unused"), null)
        fun place() = prefs.edit().putString("backup_tree", "content://a").commit()
        place()
        val before = ledger.choice(BackupTarget.FOLDER)
        ledger.choose(BackupTarget.FOLDER, emptyList())
        assertNull(ledger.choice(BackupTarget.FOLDER))
        place()
        val again = ledger.choice(BackupTarget.FOLDER)
        assertTrue(before != again)
        ledger.record(BackupTarget.FOLDER, true, 10, before)
        ledger.day(BackupTarget.FOLDER, "today", before)
        assertEquals(0L, prefs.getLong("ok_FOLDER", 0))
        assertNull(ledger.day(BackupTarget.FOLDER))
        assertFalse(BackupRun.holds(before, again, true, TargetStatus(true, true, 5)))
    }

    @Test fun aGeneralProblemRemembersWhenItBeganAndIsClearedBySuccess() {
        ledger.problem = BackupProblem.MEMORY_UNREADABLE
        val since = ledger.problemSince
        assertTrue(since > 0)
        ledger.problem = BackupProblem.MEMORY_UNREADABLE
        assertEquals(since, ledger.problemSince)
        ledger.problem = null
        assertNull(ledger.problem)
        assertEquals(0, ledger.problemSince)
    }
}
