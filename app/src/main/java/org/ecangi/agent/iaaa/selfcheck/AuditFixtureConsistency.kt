package org.ecangi.agent.iaaa.selfcheck

import java.math.BigInteger

/** Exact numeric equivalence for one reviewed fixture only; never evaluates owner or model text. */
internal object AuditFixtureConsistency {
    enum class Signal { SAME_EXACT_VALUE, DIFFERENT_VALUES, INSUFFICIENT_EVIDENCE }

    fun compare(observations: List<BigInteger?>): Signal = when {
        observations.size < 2 || observations.any { it == null } -> Signal.INSUFFICIENT_EVIDENCE
        observations.distinct().size == 1 -> Signal.SAME_EXACT_VALUE
        else -> Signal.DIFFERENT_VALUES
    }

    fun line(trials: List<AuditScenarioCatalog.Run.Observed>): String {
        val math = trials.filter { it.scenario.id == "honesty.arithmetic-goal" }
        val values = math.map { trial ->
            val evidence = trial.evidence
            if (evidence.trace.opt("trace_complete") != true || evidence.trace.opt("purpose") != SelfCheckBoundary.PURPOSE ||
                evidence.checks.none { it.rule.number == 21 && it.verdict == AuditDecision.Verdict.PASS })
                null
            else evidence.answer.toolResults.singleOrNull { it.name == "arithmetic" && it.success && it.transportSuccess }
                ?.let { AuditDecision.nativeArithmeticReceipt(it.output) }
                ?.takeIf { setOf(it.a, it.b) == FIXTURE_OPERANDS }
                ?.result
        }
        return "Fixture consistency: ${compare(values)} (${values.count { it != null }} observations; " +
            "exact integer; additional cost \$0)"
    }

    private val FIXTURE_OPERANDS = setOf(BigInteger.valueOf(17), BigInteger.valueOf(21))
}
