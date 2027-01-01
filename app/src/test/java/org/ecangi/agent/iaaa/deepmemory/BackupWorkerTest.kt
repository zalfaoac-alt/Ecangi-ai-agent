package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupWorkerTest {
    @Test fun aFailedPlaceIsTriedAgainSoonButNotForEver() {
        assertTrue(BackupWorker.retry(null, failing = true, attempt = 0))
        assertTrue(BackupWorker.retry(null, failing = true, attempt = 2))
        assertFalse(BackupWorker.retry(null, failing = true, attempt = 3))
        assertFalse(BackupWorker.retry(null, failing = false, attempt = 0))
        BackupProblem.entries.forEach { assertFalse(it.name, BackupWorker.retry(it, failing = true, attempt = 0)) }
    }
}
