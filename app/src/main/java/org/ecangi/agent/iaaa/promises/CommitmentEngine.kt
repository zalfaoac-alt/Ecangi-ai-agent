package org.ecangi.agent.iaaa.promises

/**
 * One automatic round: search what is due, understand it, compare it with later messages, then remind. The owner
 * starts none of it. Every write is refused after Stop or once the module is off.
 */
internal class CommitmentEngine(private val work: CommitmentWork) {
    private val search = CommitmentSearch(work)
    private val patience = CommitmentPatience(work)

    /** Android refused to show something in this round. */
    private var hidden = false

    private companion object {
        /** However much arrives, one search in fifteen minutes is enough. */
        const val MIN_GAP = 900_000L
    }

    /** [urgent] = something new just arrived (a mail notification, a new chat): search now, not at the next pace. */
    suspend fun round(urgent: Boolean = false) {
        if (!work.states.load().settings.on) return
        val problems = linkedSetOf<CommitmentHealth.Problem>()
        val sound = work.part { repair() }
        if (!sound) problems += CommitmentHealth.Problem.REGISTER_UNREADABLE
        var whole = true
        val searched = !sound || work.part { whole = search(urgent) } && whole
        if (!searched) problems += CommitmentHealth.Problem.SEARCH_FAILED
        // A search that failed never silences the reminders of what is already known.
        if (sound && !work.part { remember() }) problems += CommitmentHealth.Problem.REMINDERS_FAILED
        check(problems, sound)
    }

    private suspend fun search(urgent: Boolean): Boolean {
        var whole = true
        val before = work.states.load()
        val now = work.ports.now()
        val arrived = urgent && now - before.lastSearch >= MIN_GAP
        if (arrived || before.settings.search.due(before.lastSearch, now)) {
            whole = search.search(before)
            work.save { it.copy(lastSearch = now) }
            search.details()
        }
        return whole
    }

    private suspend fun remember() {
        work.write { rows -> rows.map { CommitmentLifecycle.tick(it, work.ports.now()) } }
        drafts()
        tell()
    }

    private fun repair() {
        var found = 0
        work.write { rows ->
            CommitmentHealth.repair(rows).also { after -> found = rows.zip(after).count { it.first != it.second } }
        }
        work.save { state ->
            val right = CommitmentHealth.repair(state, work.ports.now())
            val repaired = state.health.repaired + found + (if (right == state) 0 else 1)
            right.copy(health = state.health.copy(repaired = repaired))
        }
    }

    /** The end of every round: what is wrong is written down, and what only the owner can solve is told to him. */
    private fun check(problems: MutableSet<CommitmentHealth.Problem>, sound: Boolean) {
        val before = work.states.load().health
        if (hidden) problems += CommitmentHealth.Problem.NOT_SHOWN
        if (before.skipped > 0) problems += CommitmentHealth.Problem.TEXT_SKIPPED
        if (sound && CommitmentTrust.careful(work.register.load())) {
            problems += CommitmentHealth.Problem.CLOSED_WRONGLY
        }
        val now = work.ports.now()
        val today = CommitmentLifecycle.today(now).toString()
        val health = before.copy(at = now, problems = problems)
        val tell = health.serious.isNotEmpty() && before.toldOn != today
        work.requireActive()
        val told = tell && work.ports.trouble(health.serious)
        work.save { it.copy(health = health.copy(toldOn = if (told) today else before.toldOn)) }
    }

    /** Messages the owner just opened himself (WhatsApp Business), read once and not kept here. */
    suspend fun read(thread: SourceThread) {
        if (!work.states.load().settings.on) return
        work.part {
            work.optional { search.understand(thread) }
            search.details()
        }
    }

    private suspend fun drafts() {
        CommitmentDrafts.wanted(work.register.load(), work.states.load().settings, work.ports.now())
            .map { it to it.id + "/" + CommitmentLifecycle.trackOf(it).version }
            .filter { (_, turn) -> patience.used("draft", turn) < CommitmentPatience.MOST }
            .take(CommitmentDrafts.PER_RUN).forEach { (row, turn) ->
                val outcome = work.attempt { draft(row) }
                if (outcome == CommitmentWork.Outcome.UNAVAILABLE) return
                patience.use("draft", turn)
            }
    }

    private suspend fun draft(row: PromiseRecord) {
        val text = CommitmentDrafts.clean(work.ask(CommitmentDrafts.prompt(row)))
        work.write { rows ->
            CommitmentMerge.replace(rows, listOf(row)) { same ->
                same.map { it.copy(track = CommitmentLifecycle.trackOf(it).copy(draft = text)) }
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
            if (value.empty || work.ports.briefing(value)) work.save { it.copy(briefedOn = today) } else hidden = true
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
        } else hidden = true
    }
}
