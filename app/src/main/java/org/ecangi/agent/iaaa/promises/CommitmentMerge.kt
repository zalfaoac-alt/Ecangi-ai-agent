package org.ecangi.agent.iaaa.promises

/** Puts results that took time to compute back into the register as it is now, never over a newer decision. */
internal object CommitmentMerge {
    /** Applies [change] only to rows that are exactly as they were when the question was asked. */
    fun replace(
        rows: List<PromiseRecord>, asked: List<PromiseRecord>, change: (List<PromiseRecord>) -> List<PromiseRecord>
    ): List<PromiseRecord> {
        val before = asked.associateBy { it.id }
        val same = rows.filter { before[it.id] == it }
        val changed = change(same).filter(PromiseStore::isPersistable).associateBy { it.id }
        return rows.map { changed[it.id] ?: it }
    }

    /** Adds new rows once: the same source sentence is never a second commitment, whatever its state is now. */
    fun add(rows: List<PromiseRecord>, found: List<PromiseRecord>): List<PromiseRecord> {
        val ids = rows.mapTo(hashSetOf()) { it.id }
        val sources = rows.flatMapTo(hashSetOf(), PromiseIdentity::knownSources)
        val keys = rows.mapTo(hashSetOf(), PromiseIdentity::dedupeKey)
        return rows + found.filter {
            ids.add(it.id) && sources.add(PromiseIdentity.sourceKey(it)) && keys.add(PromiseIdentity.dedupeKey(it))
        }
    }
}
