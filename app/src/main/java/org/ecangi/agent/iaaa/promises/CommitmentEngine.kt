package org.ecangi.agent.iaaa.promises

/**
 * One automatic round: search what is due, understand it, compare it with later messages, then remind. The owner
 * starts none of it. Every write is refused after Stop or once the module is off.
 */
internal class CommitmentEngine(private val work: CommitmentWork) {
    private val search = CommitmentSearch(work)
    private val patience = CommitmentPatience(work)
    private val telling = CommitmentTelling(work)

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
            whole = search.search()
            work.save { it.copy(lastSearch = now) }
            search.details()
        }
        return whole
    }

    private suspend fun remember() {
        work.write { rows -> rows.map { CommitmentLifecycle.tick(it, work.ports.now()) } }
        drafts()
        telling.tell()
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
        if (telling.hidden) problems += CommitmentHealth.Problem.NOT_SHOWN
        if (before.skipped > 0) problems += CommitmentHealth.Problem.TEXT_SKIPPED
        if (sound && CommitmentTrust.careful(work.register.load())) {
            problems += CommitmentHealth.Problem.CLOSED_WRONGLY
        }
        val now = work.ports.now()
        val today = CommitmentLifecycle.today(now).toString()
        val health = before.copy(at = now, problems = problems)
        val tell = health.serious.isNotEmpty() && before.toldOn != today
        val told = tell && work.announce(work.seen()) { work.ports.trouble(health.serious) } == true
        work.save { it.copy(health = health.copy(toldOn = if (told) today else before.toldOn)) }
    }

    /** Messages the owner just opened himself (WhatsApp Business), read once and not kept here. */
    suspend fun read(
        thread: SourceThread, grant: CommitmentGrant? = work.states.grant(CommitmentSource.WHATSAPP)
    ) {
        if (grant?.holds != true) return
        work.under(CommitmentSource.WHATSAPP, grant) {
            val outcome = work.attempt { search.understand(thread) }
            // Publish only from the admitted source, not merely because an offer was queued.
            work.save {
                when (outcome) {
                    CommitmentWork.Outcome.DONE -> it.report(CommitmentSource.WHATSAPP, SourceOutcome.PARTIAL,
                        work.ports.now(), thread.texts.size)
                    CommitmentWork.Outcome.UNAVAILABLE -> it.report(CommitmentSource.WHATSAPP, SourceOutcome.UNAVAILABLE,
                        work.ports.now())
                    CommitmentWork.Outcome.SENSELESS -> it.report(CommitmentSource.WHATSAPP, SourceOutcome.FAILED,
                        work.ports.now())
                }
            }
        }
        work.part { search.details() }
    }

    private suspend fun drafts() {
        val own = work.ports.ownWordsOnly
        val rows = work.register.load().filter { !own || CommitmentOwnWords.of(it) }
        CommitmentDrafts.wanted(rows, work.states.load().settings, work.ports.now())
            .map { it to it.id + "/" + CommitmentLifecycle.trackOf(it).version }
            .filter { (_, turn) -> patience.used("draft", turn) < CommitmentPatience.MOST }
            .take(CommitmentDrafts.PER_RUN).forEach { (row, turn) ->
                val outcome = work.attempt { draft(row, own) }
                if (outcome == CommitmentWork.Outcome.UNAVAILABLE) return
                patience.use("draft", turn)
            }
    }

    private suspend fun draft(row: PromiseRecord, own: Boolean) {
        val text = CommitmentDrafts.clean(work.ask(CommitmentDrafts.prompt(row), own))
        work.write { rows ->
            CommitmentMerge.replace(rows, listOf(row)) { same ->
                same.map { it.copy(track = CommitmentLifecycle.trackOf(it).copy(draft = text)) }
            }
        }
    }
}
