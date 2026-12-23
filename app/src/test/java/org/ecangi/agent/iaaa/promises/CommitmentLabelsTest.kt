package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertEquals
import org.junit.Test

class CommitmentLabelsTest {
    @Test fun everyStageAndReasonHasItsOwnLabel() {
        val stages = CommitmentStage.entries.map(CommitmentLabels::stage)
        assertEquals(CommitmentStage.entries.size, stages.toSet().size)
        val reasons = CommitmentPriority.Reason.entries.map(CommitmentLabels::reason)
        assertEquals(CommitmentPriority.Reason.entries.size, reasons.toSet().size)
    }
}
