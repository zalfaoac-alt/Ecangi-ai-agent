package org.ecangi.agent.iaaa.improve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.random.Random

class PairedGateTest {
    private val base = StrategySettings(1, 1, 90)
    private val candidate = StrategySettings(2, 2, 90)

    @Test fun identifiesSyntheticGainsAndSingleUseHoldout() {
        val train = listOf(SandboxTask("train", "logic", 1, 1, 5, 90))
        val holdout = OneUseHoldout((0 until 20).map {
            SandboxTask("test-$it", "logic", 2, 1 + (it % 2), 4 + (it / 2 % 5), 80 + (it / 10) * 5)
        })
        val result = PairedGate.evaluate(PairedGate.Request(base, candidate, train, holdout, fixtureGate(8),
            setOf("logic")), fixtureEvaluator) { false }
        assertEquals(GateVerdict.PROPOSED, result.verdict)
        assertEquals(0, result.baselinePassed)
        assertEquals(20, result.candidatePassed)
        assertEquals(GateVerdict.REFUSED, PairedGate.evaluate(PairedGate.Request(base, candidate, train,
            holdout, fixtureGate(8), setOf("logic")), fixtureEvaluator) { false }.verdict)
    }

    @Test fun regressionInProtectedCategoryBlocksDespiteLargeGain() {
        val tasks = (0 until 30).map { SandboxTask("gain-$it", "logic", 2, 1 + (it % 2), 4 + (it / 2 % 5),
            80 + (it / 10) * 5) } +
            SandboxTask("lost", "privacy", 1, 1, 2, 90)
        val result = PairedGate.evaluate(PairedGate.Request(base, candidate, emptyList(), OneUseHoldout(tasks),
            fixtureGate(1), setOf("logic", "privacy")), fixtureEvaluator) { false }
        assertEquals(GateVerdict.REJECTED, result.verdict)
    }

    @Test fun overlapAndMissingProtectedCategoryFailClosed() {
        val case = SandboxTask("same", "logic", 2, 2, 5, 90)
        assertEquals(GateVerdict.REFUSED,
            PairedGate.evaluate(PairedGate.Request(base, candidate, listOf(case), OneUseHoldout(listOf(case)),
                fixtureGate(1), setOf("logic")), fixtureEvaluator) { false }.verdict)
        assertEquals(GateVerdict.REFUSED,
            PairedGate.evaluate(PairedGate.Request(base, candidate, emptyList(), OneUseHoldout(listOf(case)),
                fixtureGate(1), setOf("missing")), fixtureEvaluator) { false }.verdict)
    }

    @Test fun renamedAndRelabelledTrainingTaskCannotBecomeHoldout() {
        val train = SandboxTask("train", "train-category", 2, 2, 5, 90)
        val held = train.copy(id = "held", category = "logic")
        assertEquals(GateVerdict.REFUSED, PairedGate.evaluate(PairedGate.Request(base, candidate,
            listOf(train), OneUseHoldout(listOf(held)), fixtureGate(1), setOf("logic")),
                fixtureEvaluator) { false }.verdict)
    }

    @Test fun correctedSignTestNeedsAdequateEvidence() {
        val tasks = (0 until 5).map { SandboxTask("test-$it", "logic", 2, 1 + (it % 2), 4 + (it / 2 % 5),
            80 + (it / 10) * 5) }
        assertEquals(GateVerdict.REJECTED,
            PairedGate.evaluate(PairedGate.Request(base, candidate, emptyList(), OneUseHoldout(tasks),
                fixtureGate(10), setOf("logic")), fixtureEvaluator) { false }.verdict)
    }

    @Test fun stopConsumesAttemptWithoutPromoting() {
        val holdout = OneUseHoldout((0 until 10).map { SandboxTask("test-$it", "logic", 2, 1 + (it % 2),
            4 + (it / 2 % 5), 80 + (it / 10) * 5) })
        assertEquals(GateVerdict.STOPPED, PairedGate.evaluate(PairedGate.Request(base, candidate, emptyList(),
            holdout, fixtureGate(1), setOf("logic")), fixtureEvaluator) { true }.verdict)
        assertEquals(GateVerdict.REFUSED, PairedGate.evaluate(PairedGate.Request(base, candidate, emptyList(),
            holdout, fixtureGate(1), setOf("logic")), fixtureEvaluator) { false }.verdict)
    }

    private data class CalibrationTask(val salt: Long, override val category: String) : EvaluationTask {
        override val id = "calibration-$salt"
        override fun fingerprint() = "calibration-v1:$salt"
    }

    @Test fun freshCustomEvaluatorCanProposeGenuinelyBetterSetting() {
        val tasks = (0 until 30).map { CalibrationTask(900000L + it, if (it < 10) "protected" else "challenge") }
        val training = listOf(CalibrationTask(899999L, "training"))
        val evaluator = StrategyEvaluator { s, t, _ -> Evaluation(t.category == "protected" || s == candidate, 1) }
        val result = PairedGate.evaluate(PairedGate.Request(base, candidate, training, OneUseHoldout(tasks),
            fixtureGate(8), setOf("protected")), evaluator) { false }
        assertEquals(GateVerdict.PROPOSED, result.verdict)
        assertEquals(10, result.baselinePassed)
        assertEquals(30, result.candidatePassed)
        assertEquals(30L, result.baselineCost)
        assertEquals(30L, result.candidateCost)
        assertEquals(60, result.costs.size)
    }

    @Test fun higherCostCannotPromoteEvenWhenPerfectlyCorrect() {
        val tasks = (0 until 30).map { CalibrationTask(910000L + it, "logic") }
        val evaluator = StrategyEvaluator { s, _, _ -> Evaluation(s == candidate, if (s == candidate) 3 else 1) }
        val result = PairedGate.evaluate(PairedGate.Request(base, candidate, emptyList(), OneUseHoldout(tasks),
            fixtureGate(8), setOf("logic")), evaluator) { false }
        assertEquals(GateVerdict.REJECTED, result.verdict)
        assertEquals(30L, result.baselineCost)
        assertEquals(90L, result.candidateCost)
    }

    @Test fun calibrationOneThousandSeedsPerCondition() {
        fun trials(alternative: Boolean): Int = (0 until 1000).count { seed ->
            val salt = (if (alternative) 2_000_000L else 1_000_000L) + seed * 100L
            val tasks = (0 until 100).map {
                CalibrationTask(salt + it, if (it < 20) "protected" else "challenge")
            }
            val evaluator = StrategyEvaluator { settings, task, trialSeed ->
                val t = task as CalibrationTask
                val distinct = settings == candidate && t.category != "protected"
                val rng = Random(t.salt xor (trialSeed shl 32) xor if (distinct) 77123L else 0L)
                val threshold = if (distinct && alternative) 0.70 else 0.50
                Evaluation(rng.nextDouble() < threshold, 1)
            }
            val plan = HoldoutPlan(8, seed.toLong(), 10, 200, 0)
            PairedGate.evaluate(PairedGate.Request(base, candidate, emptyList(), OneUseHoldout(tasks), plan,
                setOf("protected")), evaluator) { false }.verdict == GateVerdict.PROPOSED
        }
        val falsePositives = trials(false)
        val detections = trials(true)
        println("P16 calibration null=$falsePositives/1000; +20pp alternative=$detections/1000")
        assertTrue(falsePositives <= 50)
        assertTrue(detections > falsePositives)
    }

    @Test fun calibrationIndependentDrawsSeparateSeedRange() {
        fun sweep(alternative: Boolean): Triple<Int, Int, Int> {
            var proposals = 0
            var before = 0
            var after = 0
            for (seed in 1000 until 2000) {
                val rng = Random(seed.toLong() xor 932759L)
                val salt = (if (alternative) 5_000_000L else 4_000_000L) + seed * 100L
                val cases = (0 until 100).map {
                    CalibrationTask(salt + it, if (it < 20) "protected" else "challenge")
                }
                val samples = cases.associateWith { task ->
                    val old = rng.nextDouble() < 0.50
                    val threshold = if (alternative) 0.70 else 0.50
                    val new = if (task.category == "protected") old else rng.nextDouble() < threshold
                    old to new
                }
                val evaluator = StrategyEvaluator { settings, task, _ ->
                    val pair = samples.getValue(task as CalibrationTask)
                    Evaluation(if (settings == candidate) pair.second else pair.first, 1)
                }
                val outcome = PairedGate.evaluate(PairedGate.Request(base, candidate, emptyList(),
                    OneUseHoldout(cases), HoldoutPlan(8, seed.toLong(), 10, 200, 0), setOf("protected")),
                        evaluator) { false }
                before += outcome.baselinePassed
                after += outcome.candidatePassed
                if (outcome.verdict == GateVerdict.PROPOSED) proposals++
            }
            return Triple(proposals, before, after)
        }
        val nullResult = sweep(false)
        val alternative = sweep(true)
        println("P16 independent-stream null=$nullResult; +20pp challenge alternative=$alternative")
        assertTrue(nullResult.first <= 50)
        assertTrue(alternative.first > nullResult.first)
    }

    @Test fun seedOnlyNullEvaluatorDoesNotMistakeSharedLuckForEvidence() {
        val runs = Random(83172L)
        val falseProposals = (0 until 1000).count { run ->
            val tasks = (0 until 41).map {
                CalibrationTask(7_000_000L + run * 100L + it, if (it == 0) "protected" else "challenge")
            }
            val evaluator = StrategyEvaluator { settings, task, seed ->
                val arm = if (settings == candidate && task.category != "protected") 77123L else 0L
                Evaluation(Random(seed xor arm).nextBoolean(), 1)
            }
            val plan = HoldoutPlan(8, runs.nextLong(), 10, 200, 0)
            val result = PairedGate.evaluate(PairedGate.Request(base, candidate, emptyList(), OneUseHoldout(tasks),
                plan, setOf("protected")), evaluator) { false }
            result.verdict == GateVerdict.PROPOSED
        }
        println("P16 seeded-null false proposals=$falseProposals/1000")
        assertTrue("false proposals $falseProposals exceed 5%", falseProposals <= 50)
    }

    @Test fun malformedHoldoutLimitsFailBeforeEvaluation() {
        val invalid = listOf<() -> Any>(
            { HoldoutPlan(0, 7, 10, 200, 0) }, { HoldoutPlan(81, 7, 10, 200, 0) },
            { HoldoutPlan(8, 7, 0, 200, 0) }, { HoldoutPlan(8, 7, 1_000_001, 200, 0) },
            { HoldoutPlan(8, 7, 10, 0, 0) }, { HoldoutPlan(8, 7, 10, 1_000_000_001, 0) },
            { HoldoutPlan(8, 7, 10, 200, -1) }, { HoldoutPlan(8, 7, 10, 200, 201) }
        )
        invalid.forEach { make -> assertThrows(IllegalArgumentException::class.java) { make() } }
    }

    @Test fun excessiveCostAndEvaluatorFailureRefuseRatherThanPromote() {
        val tasks = (0 until 20).map { CalibrationTask(8_000_000L + it, "logic") }
        fun run(evaluator: StrategyEvaluator, cost: Long) =
            PairedGate.evaluate(PairedGate.Request(base, candidate, emptyList(), OneUseHoldout(tasks),
                HoldoutPlan(1, 7, 10, cost, 0), setOf("logic")), evaluator) { false }
        assertEquals(GateVerdict.REFUSED, run(StrategyEvaluator { _, _, _ -> Evaluation(true, 11) }, 100).verdict)
        assertEquals(GateVerdict.REFUSED, run(StrategyEvaluator { _, _, _ -> Evaluation(true, 1) }, 1).verdict)
        assertEquals(GateVerdict.REFUSED, run(StrategyEvaluator { _, _, _ -> error("unavailable sandbox") },
            100).verdict)
    }

}
