package org.ecangi.agent.iaaa.promises

/** What the engine tells him by itself: reminders and the daily briefing, only while they still hold. */
internal class CommitmentTelling(private val work: CommitmentWork) {
    /** Android refused to show something in this round. */
    var hidden = false
        private set

    /** Reads again when he changes something just as it speaks, but not without end; the next round goes on. */
    suspend fun tell() {
        var tries = 0
        while (!say() && ++tries < TRIES) Unit
    }

    /**
     * Reminds and briefs from the register as it is saved now; nothing here needs the network. False when the
     * register changed before everything was said: what was said is recorded, and the rest is read again.
     */
    private suspend fun say(): Boolean {
        val state = work.states.load()
        val grant = work.states.grant(CommitmentSource.CALENDAR)
        val calendar = if (grant != null) work.ports.calendar() else null
        val now = work.ports.now()
        if (CommitmentSource.CALENDAR in state.settings.sources) work.save {
            it.report(CommitmentSource.CALENDAR, if (calendar == null) SourceOutcome.UNAVAILABLE else SourceOutcome.OK,
                now, calendar.orEmpty().size)
        }
        val seen = work.seen()
        val rows = work.register.load()
        val known = Known(rows, CommitmentConflicts.find(rows, calendar.orEmpty(), now), state, now, seen, grant)
        val reminded = !state.settings.alerts.due(state.lastAlert, now) || remind(known)
        return reminded && (!CommitmentBriefing.due(state, now) || brief(known))
    }

    /** What was read for this telling, and what it rests on: the register at [seen] and his permission [calendar]. */
    private class Known(
        val rows: List<PromiseRecord>, val conflicts: List<CommitmentConflicts.Conflict>, val state: CommitmentState,
        val now: Long, val seen: Long, val calendar: CommitmentGrant?
    )

    private fun brief(known: Known): Boolean {
        val now = known.now
        val value = CommitmentBriefing.of(known.rows, known.conflicts, known.state, now)
        val shown = if (value.empty) true else work.announce(known.seen, known.calendar) { work.ports.briefing(value) }
        if (shown == true) work.save { it.copy(briefedOn = CommitmentLifecycle.today(now).toString()) }
        if (shown == false) hidden = true
        return shown != null
    }

    private fun remind(known: Known): Boolean {
        val now = known.now
        val notices = CommitmentNotices.plan(known.rows, known.state.settings, now)
            .take(CommitmentNotices.MAX_PER_ALERT)
        val fresh = known.conflicts.filter { it.key !in known.state.conflicts }
        val quiet = notices.isEmpty() && fresh.isEmpty()
        val shown = if (quiet) true else work.announce(known.seen, known.calendar) { work.ports.alert(notices, fresh) }
        if (shown == true) {
            if (!quiet) work.write { current -> CommitmentNotices.delivered(current, notices, now) }
            work.save { it.copy(lastAlert = now, conflicts = it.conflicts + fresh.map { one -> one.key }) }
        }
        if (shown == false) hidden = true
        // A delivered reminder is written into the register, so the briefing after it reads it again.
        return shown != null && (quiet || shown == false)
    }

    private companion object { const val TRIES = 3 }
}
