package org.ecangi.agent.iaaa.improve

/** Trusted storage with an independently authenticated anchor; atomic compare-and-append or refuse. */
internal interface HistoryJournal {
    data class Snapshot(val records: List<ImprovementHistory.Entry>, val anchor: ImprovementHistory.Anchor)
    fun read(): Snapshot?
    fun append(expected: ImprovementHistory.Anchor, next: ImprovementHistory): Boolean
}

internal data class ImprovementRun(
    val training: List<EvaluationTask>, val holdout: List<EvaluationTask>,
    val plan: SearchPlan, val protected: Set<String>, val weakness: WeaknessTarget,
    val author: String
)

/** Does not apply settings or obtain approvals. Trusted offline evaluator is supplied, never generated. */
internal object ImprovementEngine {
    enum class State { PROPOSED, REJECTED, REFUSED, STOPPED }
    data class Report(val state: State, val search: StrategySearch.Comparison? = null,
                      val gate: PairedGate.Outcome? = null, val anchor: ImprovementHistory.Anchor? = null,
                      val reason: String? = null)

    private data class Prepared(
        val request: ImprovementRun, val history: ImprovementHistory,
        val reserved: ImprovementHistory, val domain: List<StrategySettings>, val taskDigests: Set<String>
    )

    fun run(journal: HistoryJournal, request: ImprovementRun, evaluator: StrategyEvaluator,
            now: () -> Long, stop: () -> Boolean): Report {
        if (stop()) return Report(State.STOPPED)
        val snapshot = journal.read()
        val history = snapshot?.let { ImprovementHistory.restore(it.records, it.anchor) }
        return when {
            history == null -> Report(State.REFUSED)
            history.hasLegacyReservations -> Report(State.REFUSED, anchor = history.anchor,
                reason = "Prior training manifest is unavailable")
            else -> runPrepared(journal, prepare(journal, request, history, now(), stop), evaluator, now, stop)
        }
    }

    private fun runPrepared(journal: HistoryJournal, prepared: Prepared?,
                            evaluator: StrategyEvaluator, now: () -> Long, stop: () -> Boolean): Report {
        return when {
            prepared == null -> Report(State.REFUSED)
            stop() -> Report(State.STOPPED, anchor = prepared.reserved.anchor)
            else -> evaluate(journal, prepared, evaluator, now, stop)
        }
    }

    private fun prepare(journal: HistoryJournal, input: ImprovementRun, history: ImprovementHistory,
                        at: Long, stop: () -> Boolean): Prepared? {
        val request = input.copy(training = input.training.toList(), holdout = input.holdout.toList(),
            protected = input.protected.toSet())
        return if (!valid(request, request.training, request.holdout)) null
        else reserve(journal, request, history, at, stop)
    }

    private fun reserve(journal: HistoryJournal, request: ImprovementRun,
                        history: ImprovementHistory, at: Long, stop: () -> Boolean): Prepared? {
        val domain = request.weakness.domain(history.active())
        val taskDigests = fingerprints(request.holdout)
        val trainingDigests = fingerprints(request.training)
        val protocol = ImprovementHistory.digest(
            "P16-PREDECLARED-V2", request.plan.evidence(), request.weakness.evidence(), request.author,
            request.protected.sorted().joinToString("|"),
            request.training.joinToString("\n") { ImprovementHistory.digest(it.fingerprint()) }
        )
        val reserved = history.reserveTasks(taskDigests, at, protocol, trainingDigests)
        val valid = domain.size >= request.plan.candidateCount && reserved != null
        return if (valid && !stop() && journal.append(history.anchor, requireNotNull(reserved))) {
            Prepared(request, history, reserved, domain, taskDigests)
        } else null
    }

    private fun evaluate(journal: HistoryJournal, run: Prepared, evaluator: StrategyEvaluator,
                         now: () -> Long, stop: () -> Boolean): Report {
        val request = run.request
        val search = StrategySearch.compare(request.training, request.plan, run.domain, evaluator, stop)
        val chosen = search.chosen
        return when {
            chosen == null -> Report(if (stop()) State.STOPPED else State.REFUSED, search, anchor = run.reserved.anchor)
            stop() -> Report(State.STOPPED, search, anchor = run.reserved.anchor)
            else -> {
                val gateRequest = PairedGate.Request(run.history.active(), chosen, request.training,
                    OneUseHoldout(request.holdout), request.plan.gatePlan(), request.protected)
                val gate = PairedGate.evaluate(gateRequest, evaluator, stop)
                if (gate.verdict == GateVerdict.STOPPED || stop()) {
                    Report(State.STOPPED, search, gate, run.reserved.anchor)
                } else {
                    val at = now()
                    if (stop()) Report(State.STOPPED, search, gate, run.reserved.anchor)
                    else finish(journal, run, search, gate, at)
                }
            }
        }
    }

    private fun finish(journal: HistoryJournal, run: Prepared, search: StrategySearch.Comparison,
                       gate: PairedGate.Outcome, at: Long): Report {
        val request = run.request
        val chosen = requireNotNull(search.chosen)
        val evidence = ImprovementHistory.digest(
            "P16-EVALUATION-V2", run.history.anchor.head, request.plan.evidence(), request.weakness.evidence(),
            ImprovementHistory.digest(run.taskDigests.sorted().joinToString("|")),
            request.training.joinToString("\n") { it.fingerprint() }, request.protected.sorted().joinToString("|"),
            chosen.fields().toString(), search.toString(), gate.toString()
        )
        val next = if (gate.verdict == GateVerdict.PROPOSED) run.reserved.propose(chosen, evidence, request.author, at)
            else run.reserved.reject(evidence, at)
        return if (next == null || !journal.append(run.reserved.anchor, next)) {
            Report(State.REFUSED, search, gate, run.reserved.anchor)
        } else {
            val state = when (gate.verdict) {
                GateVerdict.PROPOSED -> State.PROPOSED
                GateVerdict.REJECTED -> State.REJECTED
                else -> State.REFUSED
            }
            Report(state, search, gate, next.anchor)
        }
    }

    private fun valid(request: ImprovementRun, train: List<EvaluationTask>, held: List<EvaluationTask>): Boolean =
        train.size == request.plan.trainingSize && unique(train) && held.size in 1..MAX_CASES && unique(held) &&
            train.map { it.id }.toSet().intersect(held.map { it.id }.toSet()).isEmpty() &&
            train.map { it.fingerprint() }.toSet().intersect(held.map { it.fingerprint() }.toSet()).isEmpty() &&
            request.protected.isNotEmpty() && held.map { it.category }.containsAll(request.protected) &&
            request.weakness.valid() && request.author.matches(Regex("[a-z0-9_-]{1,40}"))

    private fun fingerprints(tasks: List<EvaluationTask>): Set<String> =
        tasks.map { ImprovementHistory.digest("P16-FIXTURE-V1", it.fingerprint()) }.toSet()

    private fun unique(tasks: List<EvaluationTask>): Boolean =
        tasks.map { it.id }.distinct().size == tasks.size &&
            tasks.map { it.fingerprint() }.distinct().size == tasks.size
}
