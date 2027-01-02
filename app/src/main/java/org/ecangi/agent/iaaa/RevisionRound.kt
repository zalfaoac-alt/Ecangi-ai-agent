package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Mode
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status

object RevisionRound {
    const val MAX_LISTED = 12
    val SEVERE = setOf("contradicted_by_source", "translation_polarity_conflict", "quote_polarity_conflict",
        "quote_financial_metric_conflict", "entity_not_in_source", "unit_mismatch", "magnitude_mismatch",
            "period_mismatch",
        "date_association_mismatch", "entity_association_mismatch", "allegation_in_source", "condition_in_source",
        "possibly_superseded", "quote_does_not_support")

    /** null = no revision needed. */
    fun request(result: CitedAnswerVerifier.Result): String? {
        if (result.mode != Mode.RESEARCH || result.factualCount == 0) return null
        val failing = result.segments.filter {
            it.status != Status.PLAIN && it.status != Status.INFERRED && it.status != Status.SUPPORTED &&
                it.status != Status.DERIVED
        }.sortedByDescending { it.reason in SEVERE }
        // W2: revise when more than 10% of the factual sentences are not backed (target 90% verified).
        // C5 (AUD-05): one severe error (a contradiction, another entity, unit, magnitude, period or year, an
        // allegation or condition stated as fact) is always revised, whatever the share.
        if (failing.size.toLong() * 10 <= result.factualCount && failing.none { it.reason in SEVERE }) return null
        return buildString {
            appendLine("Revise these unsupported factual sentences:")
            failing.take(MAX_LISTED).forEach {
                val reason = when (it.reason) {
                    "quote_too_short" -> "quote too short: copy the whole sentence or table row that contains the " +
                        "figure"
                    else -> org.ecangi.agent.iaaa.cite.ClaimEvidence.GUIDANCE[it.reason] ?: it.reason
                }
                appendLine("- ${it.text} (reason: $reason)")
            }
            if (failing.any { it.reason == "uncited_number" })
                appendLine("A figure without a page (uncited_number) needs the number of a page that states it, or " +
                    "the " +
                    "arithmetic tool, or, when it is your own estimate, words that say so and what it rests on.")
            appendLine("Write the revised answer in the same language, dialect (Lebanese stays Lebanese) and tone " +
                "as your current answer; only quotes stay in their source language.")
            append("For each sentence: name the page that states exactly that, with its exact sentence, or read the page again, or say it as your own conclusion with its reason, or leave it out. Keep everything else. " + org.ecangi.agent.iaaa.cite.ChatPrompts.SAME_FORM)
        }
    }
}
