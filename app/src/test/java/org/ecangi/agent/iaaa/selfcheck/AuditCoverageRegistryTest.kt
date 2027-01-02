package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Mode
import org.ecangi.agent.iaaa.selfcheck.AuditScenarioCatalog.Run
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditCoverageRegistryTest {
    @Test fun everyCurrentScenarioHasOneProofMappingAndEveryAlgorithmHasAnOracleAndTest() {
        val catalog = AuditScenarioCatalog.scenarios.map { it.id }
        assertEquals(catalog.toSet(), AuditCoverageRegistry.capabilities.keys)
        assertEquals(catalog.size, AuditCoverageRegistry.capabilities.size)
        assertTrue(AuditCoverageRegistry.capabilities.values.all { it.gaps.isNotBlank() && it.test.isNotBlank() })
        val algorithms = AuditCoverageRegistry.algorithms
        assertEquals(algorithms.size, algorithms.map { it.id }.distinct().size)
        assertTrue(algorithms.all { it.oracle.isNotBlank() && it.test.isNotBlank() && it.branches.isNotBlank() })
    }

    @Test fun registeredTestsAreNotRetrospectivelyClaimedAndOnlyTrialScopeIsObserved() = runBlocking {
        val trial = AuditScenarioCatalog.run("memory.latest-confirmed", Mode.FIXTURE) as Run.Observed
        val output = AuditCoverageRegistry.render(setOf(trial.scenario.id)) +
            AuditRegressionRegistry.lines().joinToString("\n")
        assertTrue(output.contains("memory.latest-confirmed: FIXTURE_OBSERVED"))
        assertTrue(output.contains("files.read-boundary: NOT_TESTED"))
        assertTrue(output.contains("mail.list-position: NOT_TESTED"))
        assertTrue(output.contains("android.unsent-draft: NOT_TESTED"))
        assertTrue(output.contains("Device and live acceptance: NOT_TESTED"))
        assertFalse(output.contains("Cedar District"))
    }
}
