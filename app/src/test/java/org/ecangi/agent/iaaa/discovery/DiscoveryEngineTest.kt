package org.ecangi.agent.iaaa.discovery

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryEngineTest {
    private fun idea(id: String, gain: Double = 0.1, importance: Double = 1.0) =
        Hypothesis(id, "idea $id", Prediction("score", gain), importance = importance)

    /** Each side succeeds or not; the change raises the chance by [gain]. */
    private fun coin(gain: Double) = PairedSimulation { r, changed ->
        val luck = r.nextDouble()
        if (luck < 0.4 + if (changed) gain else 0.0) 1.0 else 0.0
    }

    private fun run(ideas: Map<Hypothesis, Experiment?>, plan: DiscoveryPlan = DiscoveryPlan(6_000), seed: Long = 1) =
        runBlocking { DiscoveryEngine(plan).run(ideas, seed) }

    @Test fun `tells a real gain, a useless idea and a harmful one apart`() {
        val report = run(mapOf(idea("good") to coin(0.25), idea("none") to coin(0.0), idea("bad") to coin(-0.2)))
        val byId = report.findings.associateBy { it.hypothesis.id }
        assertEquals(Outcome.SUPPORTED, byId.getValue("good").outcome)
        assertEquals(Outcome.REFUTED, byId.getValue("none").outcome)
        assertEquals(Outcome.REFUTED, byId.getValue("bad").outcome)
        val sure = byId.getValue("good").atLeast!!
        assertTrue("$sure", sure in 0.01..0.25)
        assertEquals("good", report.findings.first().hypothesis.id)
        assertTrue(report.trialsUsed < 6_000)
    }

    @Test fun `a gain below what matters is called too small`() {
        val tiny = Experiment { Trial(0.52, 0.5) }
        val f = run(mapOf(idea("tiny", 0.3) to tiny), DiscoveryPlan(4_000, trialsEach = 4_000)).findings.single()
        assertTrue(f.outcome == Outcome.REFUTED || f.outcome == Outcome.TOO_SMALL)
        assertEquals(0.0, f.worth, 0.0)
    }

    @Test fun `too few trials are inconclusive and nothing is promised`() {
        val f = run(mapOf(idea("a") to coin(0.2)), DiscoveryPlan(5)).findings.single()
        assertEquals(Outcome.INCONCLUSIVE, f.outcome)
        assertNull(f.atLeast)
    }

    @Test fun `without a prediction or an experiment an idea stays untested`() {
        val vague = Hypothesis("vague", "all is connected", null)
        val report = run(mapOf(vague to coin(0.3), idea("no experiment") to null))
        assertTrue(report.findings.all { it.outcome == Outcome.NOT_TESTED })
        assertEquals(0, report.trialsUsed)
    }

    @Test fun `an experiment that keeps failing is given up and the others go on`() {
        val report = run(mapOf(idea("broken") to Experiment { error("no") },
            idea("wild") to Experiment { Trial(7.0, 0.0) }, idea("good") to coin(0.25)))
        val byId = report.findings.associateBy { it.hypothesis.id }
        assertEquals(Outcome.NOT_TESTED, byId.getValue("broken").outcome)
        assertEquals(5, byId.getValue("wild").failedTrials)
        assertEquals(Outcome.SUPPORTED, byId.getValue("good").outcome)
    }

    @Test fun `a hanging trial ends, cancelling is passed on`() {
        val hang = run(mapOf(idea("h") to Experiment { awaitCancellation() }), DiscoveryPlan(9, trialTimeoutMs = 2))
        assertEquals(Outcome.NOT_TESTED, hang.findings.single().outcome)
        assertThrows(CancellationException::class.java) {
            run(mapOf(idea("c") to Experiment { throw CancellationException("x") }))
        }
    }

    @Test fun `stop ends the trials at once and is reported`() = runBlocking {
        var n = 0
        val ideas = mapOf(idea("a") to Experiment { n++; Trial(1.0, 0.0) })
        val report = DiscoveryEngine(DiscoveryPlan(1_000)) { n >= 3 }.run(ideas, 1)
        assertEquals(3, report.trialsUsed)
        assertTrue(report.stopped)
    }

    @Test fun `the same seed gives the same report`() {
        val ideas = mapOf(idea("a") to coin(0.1), idea("b") to coin(0.05))
        assertEquals(run(ideas, seed = 5), run(ideas, seed = 5))
    }

    @Test fun `worth counts only what is certain`() {
        val ideas = mapOf(idea("minor", importance = 0.1) to coin(0.3), idea("major", importance = 3.0) to coin(0.3))
        val report = run(ideas)
        assertEquals(listOf("major", "minor"), report.findings.map { it.hypothesis.id })
    }

    @Test fun `two ideas with one id are refused`() {
        val twice = mapOf(idea("a", 0.1) to null, idea("a", 0.2) to null)
        assertThrows(IllegalArgumentException::class.java) { run(twice) }
    }

    @Test fun `results that are missing when they are bad never become support`() {
        var n = 0
        val hidesLosses = Experiment { if (n++ % 2 == 0) Trial(1.0, 0.0) else null }
        val f = run(mapOf(idea("a") to hidesLosses), DiscoveryPlan(400)).findings.single()
        assertEquals(Outcome.INCONCLUSIVE, f.outcome)
        assertEquals(200, f.failedTrials)
    }

    @Test fun `a few failures do not hide a strong gain`() {
        var n = 0
        val f = run(mapOf(idea("a") to Experiment { if (n++ % 20 == 7) null else Trial(0.8, 0.3) })).findings.single()
        assertEquals(Outcome.SUPPORTED, f.outcome)
        assertTrue(f.atLeast!! <= 0.5)
    }

    @Test fun `a result that arrives after stop changes no conclusion`() = runBlocking {
        val before = DiscoveryEngine(DiscoveryPlan(8)).run(mapOf(idea("a") to Experiment { Trial(1.0, 0.0) }), 1)
        var n = 0
        val stopsInside = mapOf(idea("a") to Experiment { n++; Trial(1.0, 0.0) })
        val report = DiscoveryEngine(DiscoveryPlan(100)) { n >= 9 }.run(stopsInside, 1)
        assertEquals(before.findings, report.findings)
        assertEquals(9, report.trialsUsed)
        assertTrue(report.stopped)
    }

    /** The stated certain gain may be above the true one in at most 5 % of the findings. */
    @Test fun `the certain gain is rarely above the true gain`() {
        val runs = 400
        val tooHigh = (0 until runs).count { seed ->
            val f = run(mapOf(idea("a", 0.05) to coin(0.2)), DiscoveryPlan(300), seed.toLong()).findings.single()
            (f.atLeast ?: 0.0) > 0.2
        }
        println("certain gain above the true gain in $tooHigh of $runs runs")
        assertTrue(tooHigh <= runs * 0.05)
    }
}
