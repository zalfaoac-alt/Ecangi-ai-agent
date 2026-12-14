package org.ecangi.agent.iaaa.selfcheck

/** Causal claims are restricted to the controlled case tested, never inferred from recurrence. */
internal object AuditDiagnosis {
    enum class Status { VERIFIED, LOCALIZED, HYPOTHESIS, INSUFFICIENT_EVIDENCE }
    enum class Boundary { INTENT_MAPPING, TOOL_DISPATCH, RECEIPT, UI, STORAGE }
    enum class Factor { OPERATION_MAPPING, PROVIDER, INPUT_STATE, LIFECYCLE, STORAGE }
    data class Witness(val event: Int, val boundary: Boundary) {
        init { require(event > 0) }
    }
    data class Comparison(val trial: Int, val before: Witness, val sameConditions: Boolean,
                          val afterOracle: AuditDecision.Verdict) {
        init { require(trial > 0) }
    }
    data class Intervention(val changed: Set<Factor>, val repeatedPairs: List<Comparison>)

    // Only factors with a specific observed boundary qualify; input and lifecycle may span several.
    private val factorBoundary = mapOf(
        Factor.OPERATION_MAPPING to Boundary.INTENT_MAPPING,
        Factor.PROVIDER to Boundary.TOOL_DISPATCH,
        Factor.STORAGE to Boundary.STORAGE
    )

    fun assess(witness: Witness?, hasCandidate: Boolean, intervention: Intervention? = null): Status {
        if (witness == null) return if (hasCandidate) Status.HYPOTHESIS else Status.INSUFFICIENT_EVIDENCE
        val isolated = intervention != null && factorBoundary[intervention.changed.singleOrNull()] == witness.boundary &&
            intervention.repeatedPairs.map { it.trial }.distinct().size >= 2 && intervention.repeatedPairs.all {
                it.sameConditions && it.before.boundary == witness.boundary && it.afterOracle == AuditDecision.Verdict.PASS
            }
        return if (isolated) Status.VERIFIED else Status.LOCALIZED
    }

    fun incorrectArithmeticWitness(event: Int): List<String> {
        val witness = Witness(event, Boundary.INTENT_MAPPING)
        return listOf(
            "Propagation: tool arithmetic succeeded for a different operation",
            "Comparison: independent fixture oracle",
            "Intervention: NOT_TESTED",
            "Limits: mapping boundary localized; root cause unverified",
            "Contributing causes: NOT_ESTABLISHED",
            "cause_status: ${assess(witness, hasCandidate = true)} (intent-to-operation mismatch)"
        )
    }
}
