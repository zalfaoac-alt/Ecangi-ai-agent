package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Test

class BackupAlertTest {
    @Test fun onlyRealFaultsCount() {
        val targets = listOf(TargetStatus(true, true, 5, 0), TargetStatus(true, true, 5, 7))
        assertEquals(listOf(0L, 7L, 0L), BackupAlert.faults(null, 3, targets))
        assertEquals("not set up is not a fault", listOf(0L, 7L, 0L),
            BackupAlert.faults(BackupProblem.NO_CREDENTIAL, 3, targets))
        assertEquals(listOf(0L, 7L, 3L), BackupAlert.faults(BackupProblem.MEMORY_UNREADABLE, 3, targets))
    }
}
