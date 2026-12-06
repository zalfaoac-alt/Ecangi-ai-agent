package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Mode
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status

object RevisionRound {
    const val MAX_LISTED = 12

    /** null = no revision needed. */
    fun request(result: CitedAnswerVerifier.Result): String? {
        if (result.mode != Mode.RESEARCH || result.factualCount == 0) return null
        val failing = result.segments.filter {
            it.status != Status.PLAIN && it.status != Status.SUPPORTED && it.status != Status.DERIVED
        }
        // W2: revise when more than 10% of the factual sentences are not backed (target 90% verified).
        if (failing.size.toLong() * 10 <= result.factualCount) return null
        return buildString {
            appendLine("Revise these unsupported factual sentences:")
            failing.take(MAX_LISTED).forEach {
                val reason = when (it.reason) {
                    "quote_too_short" -> "quote too short: show the complete relevant passage from the source"
                    else -> it.reason
                }
                appendLine("- ${it.text} (reason: $reason)")
            }
            if (failing.any { it.reason == "uncited_number" })
                appendLine("Do not use an uncited figure or a tool calculation as proof of a factual claim. " +
                    "Keep a calculation separate and say what its inputs represent.")
            appendLine("Write the revised answer in the same language, dialect (Lebanese stays Lebanese) and tone as your current answer; only quotes stay in their source language.")
            append("For each claim, use a complete verbatim passage from a page read in this request only when it directly expresses the claim. Keep translations and paraphrases in the requested language, distinguish them from direct quotes, and state when the claim is not verified. Answer with the same JSON envelope.")
        }
    }
}
