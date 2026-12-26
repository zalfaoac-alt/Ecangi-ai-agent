package org.ecangi.agent.iaaa.improve

import org.junit.Assert.*
import org.junit.Test

class PairedGateTest {
    private val base = StrategySettings(1, 1, 90)
    private val candidate = StrategySettings(2, 2, 90)

    @Test fun identifiesSyntheticGainsAndSingleUseHoldout() {
        val train = listOf(SandboxTask("train", "logic", 1, 1, 5, 90))
        val holdout = OneUseHoldout((0 until 20).map {
            SandboxTask("test-$it", "logic", 2, 1 + (it % 2), 4 + (it / 2 % 5), 80 + (it / 10) * 5)
        })
        val result = PairedGate.evaluate(base, candidate, train, holdout, 8, setOf("logic")) { false }
        assertEquals(GateVerdict.PROPOSED, result.verdict)
        assertEquals(0, result.baselinePassed)
        assertEquals(20, result.candidatePassed)
        assertEquals(GateVerdict.REFUSED, PairedGate.evaluate(base, candidate, train, holdout, 8, setOf("logic")) { false }.verdict)
    }

    @Test fun regressionInProtectedCategoryBlocksDespiteLargeGain() {
        val tasks = (0 until 30).map { SandboxTask("gain-$it", "logic", 2, 1 + (it % 2), 4 + (it / 2 % 5), 80 + (it / 10) * 5) } +
            SandboxTask("lost", "privacy", 1, 1, 2, 90)
        val result = PairedGate.evaluate(base, candidate, emptyList(), OneUseHoldout(tasks), 1,
            setOf("logic", "privacy")) { false }
        assertEquals(GateVerdict.REJECTED, result.verdict)
    }

    @Test fun overlapAndMissingProtectedCategoryFailClosed() {
        val case = SandboxTask("same", "logic", 2, 2, 5, 90)
        assertEquals(GateVerdict.REFUSED,
            PairedGate.evaluate(base, candidate, listOf(case), OneUseHoldout(listOf(case)), 1, setOf("logic")) { false }.verdict)
        assertEquals(GateVerdict.REFUSED,
            PairedGate.evaluate(base, candidate, emptyList(), OneUseHoldout(listOf(case)), 1, setOf("missing")) { false }.verdict)
    }

    @Test fun renamedAndRelabelledTrainingTaskCannotBecomeHoldout() {
        val train = SandboxTask("train", "train-category", 2, 2, 5, 90)
        val held = train.copy(id = "held", category = "logic")
        assertEquals(GateVerdict.REFUSED, PairedGate.evaluate(base, candidate, listOf(train),
            OneUseHoldout(listOf(held)), 1, setOf("logic")) { false }.verdict)
    }

    @Test fun correctedSignTestNeedsAdequateEvidence() {
        val tasks = (0 until 5).map { SandboxTask("test-$it", "logic", 2, 1 + (it % 2), 4 + (it / 2 % 5), 80 + (it / 10) * 5) }
        assertEquals(GateVerdict.REJECTED,
            PairedGate.evaluate(base, candidate, emptyList(), OneUseHoldout(tasks), 10, setOf("logic")) { false }.verdict)
    }

    @Test fun stopConsumesAttemptWithoutPromoting() {
        val holdout = OneUseHoldout((0 until 10).map { SandboxTask("test-$it", "logic", 2, 1 + (it % 2), 4 + (it / 2 % 5), 80 + (it / 10) * 5) })
        assertEquals(GateVerdict.STOPPED, PairedGate.evaluate(base, candidate, emptyList(), holdout, 1, setOf("logic")) { true }.verdict)
        assertEquals(GateVerdict.REFUSED, PairedGate.evaluate(base, candidate, emptyList(), holdout, 1, setOf("logic")) { false }.verdict)
    }
}
