package org.ecangi.agent.iaaa.discovery

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoverySpecificationTest {
    @Test fun callerMapMutationDuringTrialCannotReplaceDeclaredHypotheses() = runBlocking {
        val original = Hypothesis("old", "fixture", Prediction("score", 0.1))
        val late = original.copy(id = "late")
        val ideas = linkedMapOf<Hypothesis, Experiment?>()
        ideas[original] = Experiment { ideas.clear(); ideas[late] = null; Trial(1.0, 0.0) }
        val report = DiscoveryEngine(DiscoveryPlan(10, trialsEach = 5)).run(ideas, 42L)
        assertEquals(listOf("old"), report.findings.map { it.hypothesis.id })
    }

    @Test fun callerSourceListMutationDuringTrialCannotRewriteReportedProvenance() = runBlocking {
        val sources = mutableListOf("https://fixture.invalid/original")
        val original = Hypothesis("old", "fixture", Prediction("score", 0.1), sources)
        val report = DiscoveryEngine(DiscoveryPlan(2)).run(mapOf(original to Experiment {
            sources.clear(); sources += "https://fixture.invalid/other"; Trial(1.0, 0.0)
        }), 42L)
        assertEquals(listOf("https://fixture.invalid/original"), report.findings.single().hypothesis.sources)
    }
}
