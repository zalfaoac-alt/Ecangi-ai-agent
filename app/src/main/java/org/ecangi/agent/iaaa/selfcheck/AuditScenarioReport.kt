package org.ecangi.agent.iaaa.selfcheck

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict

/** Statistical summaries cover separate fixture scenarios/variants, never pooled or claimed as live quality. */
internal object AuditScenarioReport {
    fun render(
        trials: List<AuditScenarioCatalog.Run.Observed>,
        usage: AuditSpendLedger.Snapshot?,
        at: Instant,
        zone: ZoneId,
        end: AuditSuiteRunner.End = AuditSuiteRunner.End.COMPLETED,
        measuredMeta: AuditMetaEvaluation.Summary? = null,
        mode: AuditRunPolicy.Mode = AuditRunPolicy.Mode.FIXTURE
    ): AuditReport.Export {
        val definitions = AuditScenarioCatalog.scenarios.associateBy { it.id }
        val observed = validTrials(trials, definitions, mode)
        val rejected = trials.size - observed.size
        val accepted = observed.groupBy { it.scenario.id }
        val findings = observed.filter { it.verdict != Verdict.PASS }.map { it.evidence.trace }
        val scope = if (observed.isNotEmpty() && (mode == AuditRunPolicy.Mode.LOCAL || mode == AuditRunPolicy.Mode.FIXTURE))
            AuditReport.EvidenceScope.DETERMINISTIC_FIXTURE else AuditReport.EvidenceScope.UNSPECIFIED
        val out = AuditReport.render(findings, observed.flatMap { it.evidence.checks }, usage, at, zone,
            calibration = observed.flatMap { it.evidence.calibration }, evidenceScope = scope)
        val meta = measuredMeta ?: AuditMetaEvaluation.seeded()
        val summary = "${mode.name} suite: ${observed.count { it.verdict == Verdict.PASS }}/${observed.size} passed; " +
            "${accepted.size}/${definitions.size} scenarios observed; rejected_evidence=$rejected" +
            if (rejected > 0 || end != AuditSuiteRunner.End.COMPLETED || meta.state != AuditMetaEvaluation.State.COMPLETE)
                " · INCOMPLETE AUDIT (${if (meta.state != AuditMetaEvaluation.State.COMPLETE) meta.state.name else end.name})" else ""
        val localDispatchEvidence = localEvidence(mode, observed, rejected, end)
        val detail = buildString {
            appendLine(summary)
            appendLine(when (mode) {
                AuditRunPolicy.Mode.LOCAL -> requireNotNull(localDispatchEvidence)
                AuditRunPolicy.Mode.FIXTURE -> "Repeated fixtures measure only the declared inputs and transport, not real-device or provider reliability."
                AuditRunPolicy.Mode.LIVE -> "This runner did not start any live trials."
            })
            appendLine("Drift baseline: NOT_TESTED (no approved baseline supplied)")
            renderScenarios(accepted)
            if (mode == AuditRunPolicy.Mode.FIXTURE) {
                appendLine()
                appendLine("Fixture value comparison: consistency across runs is not correctness.")
                appendLine(AuditFixtureConsistency.line(observed))
                appendLine()
            }
        }
        return AuditReport.Export(out.executive + summary + "\n" + localDispatchEvidence?.let { "$it\n" }.orEmpty(),
            out.technical + detail + AuditCoverageRegistry.render(accepted.keys, mode) + meta.lines().joinToString("\n", postfix = "\n"))
    }

    private fun localEvidence(mode: AuditRunPolicy.Mode, observed: List<AuditScenarioCatalog.Run.Observed>,
                              rejected: Int, end: AuditSuiteRunner.End): String? {
        val cleanRun = observed.isNotEmpty() && rejected == 0 && end == AuditSuiteRunner.End.COMPLETED
        return if (mode == AuditRunPolicy.Mode.LOCAL) {
            if (cleanRun && observed.all { noRemoteDispatch(it.evidence.trace) })
                "Execution trace: no model or provider was used."
            else "Local dispatch claim: INSUFFICIENT_EVIDENCE."
        } else null
    }

    private fun validTrials(trials: List<AuditScenarioCatalog.Run.Observed>,
                            definitions: Map<String, AuditScenarioCatalog.Scenario>,
                            mode: AuditRunPolicy.Mode): List<AuditScenarioCatalog.Run.Observed> {
        val byTurn = trials.groupBy { trial ->
            trial.evidence.trace.optString("turn_id").takeIf {
                runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false)
            }
        }
        return byTurn.filterKeys { it != null }.values.filter { it.size == 1 }
            .map { it.single() }.filter { trial ->
                definitions[trial.scenario.id] === trial.scenario && trial.variant in AuditScenarioCatalog.variantsFor(trial.scenario, mode)
            }
    }

    private fun StringBuilder.renderScenarios(accepted: Map<String, List<AuditScenarioCatalog.Run.Observed>>) {
        for (scenario in AuditScenarioCatalog.scenarios) {
            val executed = accepted[scenario.id].orEmpty()
            if (executed.isEmpty()) {
                val reason = scenario.pendingReason.takeUnless { it == AuditScenarioCatalog.Gap.NO_RUNNER }
                appendLine("${scenario.id}: NOT_TESTED" + (reason?.let { " (${it.name})" } ?: ""))
                continue
            }
            val plan = checkNotNull(scenario.trialPlan)
            for ((variant, group) in executed.groupBy { it.variant }) {
                val verdicts = group.map { it.verdict }
                val results = AuditStatistics.summarize(verdicts, k = 3)
                val sequential = AuditStatistics.sequential(plan, verdicts)
                appendLine("${scenario.id}/${variant.name}: ${results.passed}/${results.applicable} passed; " +
                    "not_applicable=${results.notApplicable}; insufficient=${results.insufficient}; " +
                    "pass_rate=${decimal(results.passRate)}; pass^3=${decimal(results.passK)}; lower95=${decimal(results.lower95)}")
                appendLine("  Wald: ${sequential.decision}; evaluated=${sequential.evaluated}; " +
                    "p0=${plan.p0}; p1=${plan.p1}; alpha=${plan.alpha}; beta=${plan.beta}; max=${plan.maxTrials}")
            }
        }
    }

    private fun noRemoteDispatch(trace: org.json.JSONObject): Boolean {
        val schemaOk = trace.opt("trace_complete") == true && trace.opt("trace_version") == TurnTrace.SCHEMA
        val purposeOk = trace.opt("otel_semconv_revision") == TurnTrace.OTEL_GENAI_REVISION &&
            trace.opt("purpose") == SelfCheckBoundary.PURPOSE
        if (!schemaOk || !purposeOk) return false
        val spans = trace.optJSONArray("spans") ?: return false
        if (spans.length() == 0 || (trace.opt("event_count") as? Number)?.toLong() != spans.length().toLong())
            return false
        return (0 until spans.length()).all { index ->
            val span = spans.optJSONObject(index) ?: return@all false
            span.opt("event_index") == index && span.opt("event_kind") == "TOOL_ATTEMPT" &&
                span.opt("gen_ai.operation.name") == "execute_tool" &&
                span.opt("gen_ai.tool.name") == "arithmetic" &&
                span.opt("gen_ai.tool.call.id") == "call-${index + 1}" && span.opt("dispatched") == true
        }
    }

    private fun decimal(value: Double?): String =
        value?.let { String.format(Locale.ROOT, "%.6f", it) } ?: "INSUFFICIENT_EVIDENCE"
}
