package org.ecangi.agent.iaaa.promises

/**
 * One automatic round: search what is due, understand it, compare it with later messages, then remind. The owner
 * starts none of it. Every write is refused after Stop or once the module is off.
 */
internal class CommitmentEngine(private val work: CommitmentWork) {
    private val search = CommitmentSearch(work)

    private companion object {
        /** However much arrives, one search in fifteen minutes is enough. */
        const val MIN_GAP = 900_000L
    }

    /** [urgent] = something new just arrived (a mail notification, a new chat): search now, not at the next pace. */
    suspend fun round(urgent: Boolean = false) {
        val before = work.states.load()
        if (!before.settings.on) return
        val now = work.ports.now()
        val arrived = urgent && now - before.lastSearch >= MIN_GAP
        if (arrived || before.settings.search.due(before.lastSearch, now)) {
            search.search(before)
            work.save { it.copy(lastSearch = now) }
            work.optional { search.details() }
        }
        work.write { rows -> rows.map { CommitmentLifecycle.tick(it, work.ports.now()) } }
        work.optional { drafts() }
        tell()
    }

    /** Messages the owner just opened himself (WhatsApp Business), read once and not kept here. */
    suspend fun read(thread: SourceThread) {
        if (!work.states.load().settings.on) return
        work.optional { search.understand(thread) }
        work.optional { search.details() }
    }

    private suspend fun drafts() {
        CommitmentDrafts.wanted(work.register.load(), work.states.load().settings, work.ports.now()).forEach { row ->
            val text = CommitmentDrafts.clean(work.ask(CommitmentDrafts.prompt(row)))
            work.write { rows ->
                CommitmentMerge.replace(rows, listOf(row)) { same ->
                    same.map { it.copy(track = CommitmentLifecycle.trackOf(it).copy(draft = text)) }
                }
            }
        }
    }

    /** Reminds and briefs from the register as it is saved now; nothing here needs the network. */
    private suspend fun tell() {
        val state = work.states.load()
        val calendar = if (state.settings.allows(CommitmentSource.CALENDAR)) work.ports.calendar() else null
        val now = work.ports.now()
        if (CommitmentSource.CALENDAR in state.settings.sources) work.save {
            it.report(CommitmentSource.CALENDAR, if (calendar == null) SourceOutcome.UNAVAILABLE else SourceOutcome.OK,
                now, calendar.orEmpty().size)
        }
        val rows = work.register.load()
        val conflicts = CommitmentConflicts.find(rows, calendar.orEmpty(), now)
        if (state.settings.alerts.due(state.lastAlert, now)) remind(rows, conflicts, state, now)
        val today = CommitmentLifecycle.today(now).toString()
        if (CommitmentBriefing.due(state, now)) {
            work.requireActive()
            val value = CommitmentBriefing.of(rows, conflicts, state, now)
            if (value.empty || work.ports.briefing(value)) work.save { it.copy(briefedOn = today) }
        }
    }

    private fun remind(
        rows: List<PromiseRecord>, conflicts: List<CommitmentConflicts.Conflict>, state: CommitmentState, now: Long
    ) {
        val notices = CommitmentNotices.plan(rows, state.settings, now).take(CommitmentNotices.MAX_PER_ALERT)
        val fresh = conflicts.filter { it.key !in state.conflicts }
        work.requireActive()
        if (notices.isEmpty() && fresh.isEmpty()) work.save { it.copy(lastAlert = now) }
        else if (work.ports.alert(notices, fresh)) {
            work.write { current -> CommitmentNotices.delivered(current, notices, now) }
            work.save { it.copy(lastAlert = now, conflicts = it.conflicts + fresh.map { one -> one.key }) }
        }
    }
}
