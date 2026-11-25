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
        if (failing.size.toLong() * 5 <= result.factualCount) return null
        return buildString {
            appendLine("Revise these unsupported factual sentences:")
            failing.take(MAX_LISTED).forEach {
                val reason = if (it.reason == "quote_too_short")
                    "quote too short: copy the whole sentence or table row that contains the figure"
                else it.reason
                appendLine("- ${it.text} (reason: $reason)")
            }
            append("For each sentence: add a verbatim quote from a page you read that contains that exact figure, or read the source page again, or remove the figure. Keep everything else. Answer with the same JSON envelope.")
        }
    }
}
