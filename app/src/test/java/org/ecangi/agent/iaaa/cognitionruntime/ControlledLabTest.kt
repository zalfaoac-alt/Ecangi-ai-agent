package org.ecangi.agent.iaaa.cognitionruntime

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.CommitGate
import org.ecangi.agent.iaaa.improve.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ControlledLabTest {
    @Test fun oneUseLaboratoryHasDurableEvidenceAndCannotApplyStrategy() {
        val dir = Files.createTempDirectory("cognition-lab").toFile()
        val j = requireNotNull(openCognitionJournal(dir, CommitGate.ALWAYS))
        val weakness = WeaknessFinder.Weakness(WeaknessFinder.Source.FAILURE_LOG, "synthetic", 4, null, false)
        val report = ControlledLab.review(j, weakness, StrategyKnob.entries.toSet()) { false }
        assertNotNull(report.search)
        assertFalse(ControlledLab.result(report, true).getBoolean("applied"))
        assertFalse(ControlledLab.result(report, false).getBoolean("ok"))
        assertEquals("HISTORY_READBACK_UNVERIFIED", ControlledLab.result(report, false).getString("status"))
        val reopened = requireNotNull(openCognitionJournal(dir, CommitGate.ALWAYS))
        val snapshot = requireNotNull(reopened.read())
        val history = requireNotNull(ImprovementHistory.restore(snapshot.records, snapshot.anchor))
        assertEquals(ControlledLab.baseline, history.active())
        assertTrue(snapshot.records.none { it.kind == ImprovementHistory.Kind.ACCEPTED })
        assertEquals(ImprovementEngine.State.REFUSED, ControlledLab.review(reopened, weakness,
            StrategyKnob.entries.toSet()) { false }.state)
    }

    @Test fun discoveryUsesOnlyDeclaredSafeSandboxAndNeverRunsWhenStopped() = runBlocking {
        val candidate = StrategySettings(2, 2, 95)
        val report = ControlledLab.discover(emptyList(), candidate) { false }
        assertEquals("strategy-lab", report.findings.single().hypothesis.id)
        assertTrue(report.trialsUsed in 1..128)
        val halted = ControlledLab.discover(emptyList(), candidate) { true }
        assertEquals(0, halted.trialsUsed)
        assertTrue(halted.stopped)
    }

    @Test fun discoveryCatalogueNeverReusesTrainingOrHoldoutContent() {
        val domain = ControlledLab.discoveryDomain()
        assertTrue(domain.isNotEmpty())
        assertTrue(domain.none { it.fingerprint() in ControlledLab.reservedFingerprints() })
        assertEquals(domain.size, domain.map { it.fingerprint() }.toSet().size)
    }
}
