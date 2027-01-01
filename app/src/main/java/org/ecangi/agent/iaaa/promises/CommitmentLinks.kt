package org.ecangi.agent.iaaa.promises

/** What a commitment waits for. Links live on the record itself; nothing else is changed when one moves. */
internal object CommitmentLinks {
    /** Why a commitment cannot move yet: the open ones it needs, and the ones that failed. */
    data class Block(val waitingFor: List<PromiseRecord>, val broken: List<PromiseRecord>,
                     val missingIds: Set<String> = emptySet()) {
        val blocked: Boolean get() = waitingFor.isNotEmpty() || broken.isNotEmpty() || missingIds.isNotEmpty()
    }

    fun block(row: PromiseRecord, all: Map<String, PromiseRecord>): Block {
        val ids = CommitmentLifecycle.trackOf(row).needs
        val needed = ids.mapNotNull(all::get)
        val broken = needed.filter {
            CommitmentLifecycle.trackOf(it).stage in setOf(CommitmentStage.CANCELLED, CommitmentStage.DISPUTED)
        }
        return Block(needed.filter { it.status == PromiseStatus.OPEN && it !in broken }, broken, ids - all.keys)
    }

    /** Everything that waits for [id], directly or through another commitment. */
    fun dependents(id: String, rows: List<PromiseRecord>): Set<String> {
        val found = linkedSetOf<String>()
        val queue = ArrayDeque(listOf(id))
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            rows.filter { current in CommitmentLifecycle.trackOf(it).needs && found.add(it.id) }
                .forEach { queue += it.id }
        }
        return found - id
    }

    /** Adds the known links of [needs] that would not close a circle; the rest are refused and returned. */
    fun link(row: PromiseRecord, needs: Set<String>, rows: List<PromiseRecord>): Pair<PromiseRecord, Set<String>> {
        val known = rows.mapTo(hashSetOf()) { it.id }
        val circular = dependents(row.id, rows) + row.id
        val accepted = needs.filterTo(linkedSetOf()) { it in known && it !in circular }
        val track = CommitmentLifecycle.trackOf(row)
        val next = if (accepted.isEmpty()) row else row.copy(track = track.copy(needs = track.needs + accepted))
        return next to needs - accepted
    }
}
