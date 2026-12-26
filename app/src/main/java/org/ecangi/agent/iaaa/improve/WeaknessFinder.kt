package org.ecangi.agent.iaaa.improve

import org.ecangi.agent.iaaa.learning.ExperienceState
import org.ecangi.agent.iaaa.learning.LearningAnalyst
import org.ecangi.agent.iaaa.learning.SuggestionKind
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import java.time.LocalDate

/** Read-side adapter to existing evidence; never persists examples, logs, personal data or inferred failures. */
internal object WeaknessFinder {
    enum class Source { FAILURE_LOG, EXPERIENCE, AUDIT }
    data class Weakness(val source: Source, val reference: String, val failures: Int,
                        val opportunities: Int?, val critical: Boolean)

    fun rank(events: List<FailureLog.Event>, state: ExperienceState, audit: List<AuditRuleRegistry.Result>,
             day: LocalDate, now: Long): List<Weakness> {
        val logged = ImprovementProposals.from(events.filter { it.time <= now }, now).map {
            Weakness(Source.FAILURE_LOG, it.id, it.count, null, it.touchesSafety)
        }
        val experience = LearningAnalyst.suggestions(state, day, emptySet())
            .filter { it.kind == SuggestionKind.WEAK_ROUTE }
            .map { Weakness(Source.EXPERIENCE, it.id, it.count, it.total, false) }
        val audited = audit.groupBy { it.rule.number to it.rule.version }.values.mapNotNull { results ->
            val fail = results.count { it.verdict == Verdict.FAIL }
            val checked = results.count { it.verdict == Verdict.FAIL || it.verdict == Verdict.PASS }
            if (fail == 0) null else {
                val rule = results.first().rule
                Weakness(Source.AUDIT, "R${rule.number}:v${rule.version}", fail, checked,
                    results.any { it.criticalFailure })
            }
        }
        // Do not combine overlapping failure-log and experience counts or pretend failure-only logs have a rate.
        return (logged + experience + audited).sortedWith(compareByDescending<Weakness> { it.critical }
            .thenByDescending { it.failures }.thenBy { it.source }.thenBy { it.reference })
    }
}
