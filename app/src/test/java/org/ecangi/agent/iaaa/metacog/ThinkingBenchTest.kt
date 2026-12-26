package org.ecangi.agent.iaaa.metacog

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.SplittableRandom
import kotlin.random.Random

/**
 * SIMULATION, not a measurement of a real model. It asks one thing: given answerers that share mistakes, what does each
 * rule for combining their answers do? All methods get the same questions. The numbers below are assumptions, written
 * down before the first run: 20 % of the questions are traps where the model repeats one popular mistake (75 %), and a
 * different method gets out of the trap in 30 % of the cases; on the rest one path is right in 70 %.
 */
class ThinkingBenchTest {
    private class Question(seed: Int) {
        private val r = separate(seed)
        val trap = r.nextDouble() < 0.2
        val checkable = r.nextDouble() < 0.5
        private val escapes = Strategy.entries.associateWith { it != Strategy.DIRECT && r.nextDouble() < 0.3 }
        fun answer(strategy: Strategy, draw: Random): String {
            val p = draw.nextDouble()
            return if (trap && !escapes.getValue(strategy)) when {
                p < 0.75 -> "popular"; p < 0.90 -> TRUTH; else -> "w${draw.nextInt(5)}"
            } else if (p < 0.70) TRUTH else "w${draw.nextInt(5)}"
        }
    }

    private class Score(val name: String) {
        var right = 0; var sure = 0; var sureWrong = 0; var calls = 0; var n = 0
        fun add(answer: String?, isSure: Boolean, used: Int) {
            n++; calls += used
            if (answer == TRUTH) right++
            if (isSure) { sure++; if (answer != TRUTH) sureWrong++ }
        }
        val wrongWhenSure get() = sureWrong.toDouble() / sure.coerceAtLeast(1)
        override fun toString() = "%-34s right %.3f | says sure %.3f | wrong when sure %.3f | calls %.2f"
            .format(Locale.ROOT, name, right.toDouble() / n, sure.toDouble() / n, wrongWhenSure, calls.toDouble() / n)
    }

    private fun counts(answers: List<String>) =
        answers.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }

    private fun fixedVote(q: Question, seed: Int, paths: Int, s: Score) {
        val draw = separate(seed)
        s.add(counts(List(paths) { q.answer(Strategy.DIRECT, draw) }).first().key, true, paths)
    }

    /** The published rule: confidence 0.95, at most [max] samples of one prompt. */
    private fun adaptive(q: Question, seed: Int, max: Int, s: Score) {
        val draw = separate(seed)
        val got = ArrayList<String>()
        var p = 0.0
        while (got.size < max && p < 0.95) {
            got += q.answer(Strategy.DIRECT, draw)
            val c = counts(got)
            p = Agreement.confidence(c[0].value.toDouble(), c.getOrNull(1)?.value?.toDouble() ?: 0.0)
        }
        s.add(counts(got).first().key, p >= 0.95, got.size)
    }

    private fun eagle(q: Question, seed: Int, checks: Boolean, s: Score) = runBlocking {
        val draw = separate(seed)
        var used = 0
        val engine = MetacognitiveEngine({ strategy, _ -> used++; PathAnswer(q.answer(strategy, draw), "model") },
            { if (checks && q.checkable) Check(it == TRUTH, true, "recalculated") else null })
        val f = engine.solve(TaskProfile(TaskKind.LOGIC, Stakes.HIGH, q.checkable), Effort(8, 0.9))
        s.add(f.answer, f.verdict == Verdict.VERIFIED || f.verdict == Verdict.AGREED, used)
    }

    @Test fun `simulated comparison with fixed and adaptive voting`() {
        val s = listOf("one answer", "vote of 5", "vote of 8", "Adaptive-Consistency, max 8",
            "engine without checks, max 8", "engine, half can be checked, max 8").map(::Score)
        repeat(20_000) { i ->
            val q = Question(i)
            val seed = 1_000_000 + i
            fixedVote(q, seed, 1, s[0]); fixedVote(q, seed, 5, s[1]); fixedVote(q, seed, 8, s[2])
            adaptive(q, seed, 8, s[3]); eagle(q, seed, false, s[4]); eagle(q, seed, true, s[5])
        }
        println("SIMULATION, 20000 questions\n" + s.joinToString("\n"))
        assertTrue(s[5].right > s[2].right && s[5].right > s[3].right)
        assertTrue(s[5].wrongWhenSure < s[3].wrongWhenSure)
    }

    private companion object {
        const val TRUTH = "truth"

        /** Neighbouring seeds of Kotlin's Random are related; mixed ones are not. */
        fun separate(seed: Int) = Random(SplittableRandom(seed.toLong()).nextLong())
    }
}
