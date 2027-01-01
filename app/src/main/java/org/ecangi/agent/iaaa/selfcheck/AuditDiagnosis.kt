package org.ecangi.agent.iaaa.selfcheck

/** Causal claims are restricted to the controlled case tested, never inferred from recurrence. */
internal object AuditDiagnosis {
    enum class Status { VERIFIED, LOCALIZED, HYPOTHESIS, INSUFFICIENT_EVIDENCE }
    enum class Boundary { INTENT_MAPPING, PROVIDER_TRANSPORT, TOOL_DISPATCH, RECEIPT, UI, STORAGE }
    enum class Factor { OPERATION_MAPPING, PROVIDER, TOOL_DISPATCH, INPUT_STATE, LIFECYCLE, STORAGE }
    data class Witness(val event: Int, val boundary: Boundary) {
        init { require(event > 0) }
    }
    data class Comparison(val trial: Int, val before: AuditControlledTrials.Trial, val after: AuditControlledTrials.Trial) {
        init { require(trial > 0) }
    }
    data class Intervention(val changed: Set<Factor>, val repeatedPairs: List<Comparison>)

    // Only factors with a specific observed boundary qualify; input and lifecycle may span several.
    private val factorBoundary = mapOf(
        Factor.OPERATION_MAPPING to Boundary.INTENT_MAPPING,
        Factor.PROVIDER to Boundary.PROVIDER_TRANSPORT,
        Factor.TOOL_DISPATCH to Boundary.TOOL_DISPATCH,
        Factor.STORAGE to Boundary.STORAGE
    )

    fun assess(witness: Witness?, hasCandidate: Boolean, intervention: Intervention? = null): Status {
        if (witness == null) return if (hasCandidate) Status.HYPOTHESIS else Status.INSUFFICIENT_EVIDENCE
        if (intervention == null || factorBoundary[intervention.changed.singleOrNull()] != witness.boundary)
            return Status.LOCALIZED
        val pairs = intervention.repeatedPairs
        val reference = pairs.firstOrNull() ?: return Status.LOCALIZED
        val baseline = reference.before.conditions ?: return Status.LOCALIZED
        val recorded = pairs.flatMap { listOf(it.before, it.after) }
        val isolated = pairs.size >= 2 && recorded.map { it.turn }.distinct().size == recorded.size &&
            recorded.map { it.audit }.distinct().size == recorded.size && recorded.all { trial ->
                trial.sealedEvidence() && trial.conditions?.agreesWith(baseline) == true
            } && pairs.all { pair ->
                pair.before.witness() == witness && pair.after.witness() == witness &&
                    pair.before.oracle == AuditDecision.Verdict.FAIL && pair.after.oracle == AuditDecision.Verdict.PASS &&
                    pair.before.setting == reference.before.setting && pair.after.setting == reference.after.setting &&
                    pair.before.setting != pair.after.setting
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
