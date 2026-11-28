package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DiagnosticsWorkerTest {
    /** The daily check has its own unique work name: it never replaces or cancels the task worker's queue. */
    @Test fun itsOwnWorkName() = assertNotEquals(ExecutionTasks.WORK, DiagnosticsWorker.WORK)
}
