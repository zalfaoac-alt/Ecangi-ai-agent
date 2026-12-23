package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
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
