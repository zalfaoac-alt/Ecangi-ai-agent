package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditControlledTrials.Case
import org.ecangi.agent.iaaa.selfcheck.AuditControlledTrials.Setting
import org.ecangi.agent.iaaa.selfcheck.AuditControlledTrials.Trial
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditControlledTrialsTest {
    @Test fun sealedFixtureEvidenceRejectsMissingSnapshotOrCondition() = runBlocking {
        val complete = Trial.run(Case.ARITHMETIC, Setting.CORRECT_MAPPING)
        val missingSnapshot = Trial.run(Case.ARITHMETIC, Setting.CORRECT_MAPPING, omitSnapshot = true)
        val missingSeed = Trial.run(Case.ARITHMETIC, Setting.CORRECT_MAPPING, seed = 102, omitSeed = true)
        assertTrue(complete.sealedEvidence())
        assertFalse(missingSnapshot.sealedEvidence())
        assertFalse(missingSeed.sealedEvidence())
        assertNotEquals(complete.controlledSeed, missingSeed.controlledSeed)
        assertNotEquals(complete.turn, missingSeed.turn)
    }
}
