package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.cognitive.Lessons

/** What this engine gives to, and takes from, Eagle's one learning store. Lessons shape reading, never permissions. */
internal object CommitmentLessons {
    const val MARK = "Commitments: "
    private const val BUDGET = 1500

    /** The lesson in one decision, or null when the decision teaches nothing about reading. */
    fun of(row: PromiseRecord, action: CommitmentOwner.Action): String? = when (action) {
        CommitmentOwner.Action.NOT_A_COMMITMENT ->
            "${MARK}a sentence like \"${row.evidenceQuote}\" is not a commitment for him."
        CommitmentOwner.Action.WRONG_SIDE -> {
            val side = if (row.kind == PromiseKind.OWED_BY_OWNER) "the other person" else "the owner"
            "${MARK}in a sentence like \"${row.evidenceQuote}\", $side is the one who must act."
        }
        else -> null
    }

    /** His stated rules and this engine's own corrections, newest first, within a small budget.
     *  A correction quotes the sentence it is about, whatever source that came from: [ownWords] leaves those out. */
    fun note(entries: List<SovereignMemory.Entry>, ownWords: Boolean = false): String {
        var used = 0
        return entries.filter { it.key.startsWith(Lessons.PREFIX) }
            .filter { Lessons.basis(it) == Lessons.Basis.STATED || Lessons.rule(it).startsWith(MARK) }
            .filterNot { ownWords && MARK.trim() in Lessons.rule(it) }
            .sortedByDescending { it.timestamp }.map { "- " + CommitmentReader.safe(Lessons.rule(it)) }
            .takeWhile { used += it.length; used <= BUDGET }.joinToString("\n")
    }
}
