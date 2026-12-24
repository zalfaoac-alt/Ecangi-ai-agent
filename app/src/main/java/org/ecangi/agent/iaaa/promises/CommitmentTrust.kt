package org.ecangi.agent.iaaa.promises

/**
 * How far the engine may trust its own conclusions. When the owner undoes what it concluded alone, it goes back to
 * asking him, and it acts alone again only after enough of its next conclusions were accepted.
 */
internal object CommitmentTrust {
    private const val RECENT = 20
    private const val FEWEST_ERRORS = 2
    private const val ONE_IN = 5

    private class Judged(val at: Long, val wrong: Boolean)

    fun careful(rows: List<PromiseRecord>): Boolean {
        val recent = rows.flatMap(::judged).sortedBy { it.at }.takeLast(RECENT)
        val wrong = recent.count { it.wrong }
        return wrong >= FEWEST_ERRORS && wrong * ONE_IN >= recent.size
    }

    /** Conclusions drawn from messages: made alone, or offered and accepted by him. */
    private fun judged(row: PromiseRecord): List<Judged> {
        val history = CommitmentLifecycle.trackOf(row).history
        return history.mapIndexedNotNull { index, change ->
            val later = history.drop(index + 1).firstOrNull { it.by != CommitmentActor.ENGINE }
            val undone = change.by == CommitmentActor.EVIDENCE && change.stage.closed &&
                later?.by == CommitmentActor.OWNER && !later.stage.closed
            if (change.proof == null) null else Judged(change.at, undone)
        }
    }
}
