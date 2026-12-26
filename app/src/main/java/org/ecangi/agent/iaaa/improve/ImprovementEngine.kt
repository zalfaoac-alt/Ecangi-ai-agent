package org.ecangi.agent.iaaa.improve

/**
 * Outer trusted storage contract: preserve an independently trusted anchor; atomic compare-and-append
 * or refuse. No implicit bootstrap, no rewriting an existing journal, and no candidate access.
 * Production adapter and authenticated approval are outside this isolated module.
 */
internal interface HistoryJournal {
    data class Snapshot(val records: List<ImprovementHistory.Entry>, val anchor: ImprovementHistory.Anchor)
    fun read(): Snapshot?
    fun append(expected: ImprovementHistory.Anchor, next: ImprovementHistory): Boolean
}

/** Does not apply settings or obtain approvals. Stops at a synthetic proposal or explicit rejection. */
internal object ImprovementEngine {
    enum class State { PROPOSED, REJECTED, REFUSED, STOPPED }
    data class Report(val state: State, val search: StrategySearch.Comparison? = null, val gate: PairedGate.Outcome? = null,
                      val anchor: ImprovementHistory.Anchor? = null)

    fun run(journal: HistoryJournal, training: List<SandboxTask>, holdout: List<SandboxTask>, seed: Long,
            protected: Set<String>, author: String, now: () -> Long, stop: () -> Boolean): Report {
        val train = training.toList()
        val held = holdout.toList()
        val categories = protected.toSet()
        if (train.size != 16 || train.map { it.id }.distinct().size != train.size ||
            train.map { it.fingerprint() }.distinct().size != train.size ||
            held.size !in 1..2000 || held.map { it.id }.distinct().size != held.size ||
            held.map { it.fingerprint() }.distinct().size != held.size ||
            train.map { it.id }.toSet().intersect(held.map { it.id }.toSet()).isNotEmpty() ||
            train.map { it.fingerprint() }.toSet().intersect(held.map { it.fingerprint() }.toSet()).isNotEmpty() ||
            categories.isEmpty() || !held.map { it.category }.containsAll(categories) ||
            !author.matches(Regex("[a-z0-9_-]{1,40}"))) return Report(State.REFUSED)
        if (stop()) return Report(State.STOPPED)
        val snapshot = journal.read() ?: return Report(State.REFUSED)
        val history = ImprovementHistory.restore(snapshot.records, snapshot.anchor) ?: return Report(State.REFUSED)
        // IDs, ordering and seed cannot turn an already used holdout definition into a fresh one.
        val taskDigests = held.map { ImprovementHistory.digest("P16-FIXTURE-V1", it.fingerprint()) }.toSet()
        val holdoutDigest = ImprovementHistory.digest(*taskDigests.sorted().toTypedArray())
        val reserved = history.reserveTasks(taskDigests, now()) ?: return Report(State.REFUSED)
        if (!journal.append(history.anchor, reserved)) return Report(State.REFUSED)
        if (stop()) return Report(State.STOPPED, anchor = reserved.anchor)
        val search = StrategySearch.compare(train, 64, seed, stop)
        val chosen = search.chosen ?: return Report(State.STOPPED, search, anchor = reserved.anchor)
        val gate = PairedGate.evaluate(history.active(), chosen, train, OneUseHoldout(held), 8, categories, stop)
        if (gate.verdict == GateVerdict.STOPPED || stop()) return Report(State.STOPPED, search, gate, reserved.anchor)
        val evidence = ImprovementHistory.digest("P16-SYNTHETIC-V1", history.anchor.head, holdoutDigest, seed.toString(),
            train.joinToString("\n") { it.fingerprint() }, categories.sorted().joinToString("|"),
            chosen.fields().toString(), search.toString(), gate.toString())
        val next = if (gate.verdict == GateVerdict.PROPOSED) reserved.propose(chosen, evidence, author, now())
            else reserved.reject(evidence, now())
        if (next == null || stop()) return Report(State.STOPPED, search, gate, reserved.anchor)
        if (!journal.append(reserved.anchor, next)) return Report(State.REFUSED, search, gate, reserved.anchor)
        return Report(if (gate.verdict == GateVerdict.PROPOSED) State.PROPOSED else State.REJECTED, search, gate, next.anchor)
    }
}
