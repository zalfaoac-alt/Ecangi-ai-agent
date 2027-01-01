package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.R
import org.ecangi.agent.iaaa.deepmemory.BackupProblem
import org.ecangi.agent.iaaa.deepmemory.BackupTarget
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.Missing
import org.ecangi.agent.iaaa.deepmemory.TargetStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveryTextTest {
    @Test fun everyStateHasItsOwnSentence() {
        val all = Missing.entries.map(RecoveryText::of) + BackupProblem.entries.map(RecoveryText::of) +
            Credential.entries.map(RecoveryText::of) + BackupTarget.entries.map(RecoveryText::of)
        assertEquals(all.size, all.toSet().size)
    }

    @Test fun aFailureIsSaidBeforeAnOlderSuccess() {
        assertEquals(R.string.recovery_failing to 9L, RecoveryText.state(TargetStatus(true, true, 5, 9)))
        assertEquals(R.string.recovery_last to 5L, RecoveryText.state(TargetStatus(true, true, 5, 0)))
        assertEquals(R.string.recovery_never to 0L, RecoveryText.state(TargetStatus(true, true)))
    }
}
