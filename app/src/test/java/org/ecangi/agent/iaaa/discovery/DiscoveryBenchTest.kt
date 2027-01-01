package org.ecangi.agent.iaaa.discovery

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.sqrt

/**
 * SIMULATION with known truth: 20 ideas, 5 of them real (gain 0.15) and 15 without any effect, 300 rounds, at most 400
 * trials for each idea. Compared with what is often done: test each idea alone, look every 20 trials, and stop as soon
 * as the usual 5 % test says yes.
 */
class DiscoveryBenchTest {
    private class Score(val name: String) {
        var share = 0.0; var hits = 0; var trials = 0L; var rounds = 0
        fun add(found: Set<Int>, used: Int) {
            rounds++; trials += used
            val real = found.count { it < REAL }
            hits += real
            if (found.isNotEmpty()) share += (found.size - real).toDouble() / found.size
        }
        val falseShare get() = share / rounds
        override fun toString() = "%-30s false among findings %.3f | real ideas found %.3f | trials %d"
            .format(Locale.ROOT, name, falseShare, hits.toDouble() / (rounds * REAL), trials / rounds)
    }

    private fun coin(idea: Int) = PairedSimulation { r, changed ->
        val luck = r.nextDouble()
        val own = r.nextDouble()
        val chance = 0.4 + if (changed && idea < REAL) 0.15 else 0.0
        // Half of the luck is shared by both sides, half is not.
        if ((if (r.nextBoolean()) luck else if (changed) own else 1 - own) < chance) 1.0 else 0.0
    }

    private fun peeking(seed: Long, s: Score) = runBlocking {
        val found = HashSet<Int>()
        var used = 0
        for (idea in 0 until IDEAS) {
            val gains = ArrayList<Double>()
            while (gains.size < EACH && idea !in found) {
                repeat(20) { gains += coin(idea).trial(TrialSeeds.of(seed, idea, gains.size)).gain }
                val mean = gains.average()
                val spread = sqrt(gains.sumOf { (it - mean) * (it - mean) } / (gains.size - 1))
                if (spread > 0 && mean / (spread / sqrt(gains.size.toDouble())) > 1.645) found += idea
            }
            used += gains.size
        }
        s.add(found, used)
    }

    private fun engine(seed: Long, s: Score) = runBlocking {
        val ideas = (0 until IDEAS).associate { i ->
            Hypothesis("$i", "idea $i", Prediction("score", 0.1)) to coin(i)
        }
        val report = DiscoveryEngine(DiscoveryPlan(IDEAS * EACH, trialsEach = EACH)).run(ideas, seed)
        s.add(report.findings.filter { it.outcome == Outcome.SUPPORTED || it.outcome == Outcome.TOO_SMALL }
            .map { it.hypothesis.id.toInt() }.toSet(), report.trialsUsed)
    }

    @Test fun `simulated comparison with testing each idea alone and stopping at the first yes`() {
        val usual = Score("each alone, stop at first yes")
        val engine = Score("engine, at most 5 % false")
        repeat(300) { peeking(it.toLong(), usual); engine(it.toLong(), engine) }
        println("SIMULATION, 300 rounds of 20 ideas\n$usual\n$engine")
        assertTrue(engine.falseShare <= 0.05)
        assertTrue(engine.falseShare < usual.falseShare)
    }

    private companion object { const val IDEAS = 20; const val REAL = 5; const val EACH = 400 }
}
