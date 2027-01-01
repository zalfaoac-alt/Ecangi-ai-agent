package org.ecangi.agent.iaaa.promises

/** Reads the owner's allowed sources, finds commitments in them and compares open ones with what came later. */
internal class CommitmentSearch(private val work: CommitmentWork) {
    private companion object { const val DETAIL_ROUNDS = 3 }
    private val patience = CommitmentPatience(work)

    /** Each source on its own: one that breaks is reported and never keeps the others from being read. */
    suspend fun search(): Boolean = listOf(
        work.under(CommitmentSource.GMAIL) { searchMail() },
        work.under(CommitmentSource.CHATS) {
            if (!work.ports.ownWordsOnly) work.save(CommitmentOwnWords::again)
            take(CommitmentSource.CHATS, work.ports.chats(work.states.load()))
        },
        work.under(CommitmentSource.FILES) {
            take(CommitmentSource.FILES, work.ports.files(work.states.load(), work.gate::granted))
        }
    ).all { it }

    private suspend fun searchMail() {
        val mail = work.ports.mail(work.states.load(), work.gate::granted)
        // The scan saved bare rows; their messages carry the time they were really written.
        val written = mail.threads.flatMap { it.texts }.filter { it.at > 0 }.associate { it.id to it.at }
        work.write { rows ->
            rows.map { row ->
                val at = written[row.sourceMessageId]
                if (row.track != null || at == null) row else CommitmentLifecycle.trackOf(row).let { track ->
                    row.copy(track = track.copy(origin = track.origin.copy(sentAt = at)))
                }
            }
        }
        // A conversation is compared under the route that saved it, whichever route read it now.
        val saved = work.register.load()
        val owners = saved.filter { CommitmentLifecycle.trackOf(it).origin.channel == CommitmentChannel.GMAIL }
            .associate { it.sourceThreadId to it.sourceAccount }
        val threads = mail.threads.map { it.copy(account = owners[it.id] ?: it.account) }
        val missed = CommitmentTurns(work, ::compare).all(threads)
        val outcome = if (missed.isEmpty()) mail.report else mail.report.copy(outcome = SourceOutcome.PARTIAL)
        work.save { current ->
            // What was compared is remembered; what was missed is searched again, so a busy day always moves forward.
            val read = mail.state.threads.filterKeys { it.substringAfterLast('/') !in missed }
            current.copy(mail = if (missed.isEmpty()) mail.state.mail else current.mail, threads = read,
                reports = current.reports + (CommitmentSource.GMAIL to outcome))
        }
    }

    private suspend fun take(source: CommitmentSource, read: CommitmentPorts.Texts) {
        // A past chosen deeper is not known yet, and that is asked note by note while they are understood.
        work.save { it.copy(chatsKnown = minOf(it.chatsKnown, read.state.chatsKnown)) }
        val understood = CommitmentTurns(work, ::understand).all(read.threads).isEmpty()
        val report = if (understood) read.report else read.report.copy(outcome = SourceOutcome.PARTIAL)
        work.save { current ->
            val progress = if (understood) read.state else current
            current.copy(chatsTo = progress.chatsTo, chatsFrom = progress.chatsFrom,
                chatsRead = progress.chatsRead, files = progress.files,
                health = current.health.copy(skipped = current.health.skipped + if (understood) read.skipped else 0),
                reports = current.reports + (source to report))
        }
    }

    suspend fun understand(thread: SourceThread) {
        val state = work.states.load()
        val chat = thread.channel == CommitmentChannel.CHAT
        val fresh = if (chat) thread.copy(texts = thread.texts.filter { it.at > state.chatsKnown }) else thread
        val found = if (fresh.texts.isEmpty()) emptyList() else work.inOwnWords(chat) { own ->
            val lessons = if (state.settings.learn) work.ports.lessons(own) else ""
            CommitmentReader.records(fresh, work.ask(CommitmentReader.prompt(fresh, lessons), own), work.ports.now())
        }
        // Compared before the new ones are added, so a message never closes a commitment it creates.
        if (thread.channel != CommitmentChannel.FILE) compare(thread)
        work.write { rows -> CommitmentMerge.add(rows, found) }
    }

    private suspend fun compare(thread: SourceThread) =
        work.inOwnWords(thread.channel == CommitmentChannel.CHAT) { own -> compare(thread, own) }

    private suspend fun compare(thread: SourceThread, own: Boolean) {
        val rows = work.register.load()
        val open = CommitmentReconciler.candidates(rows.filter { !own || CommitmentOwnWords.of(it) }, thread)
        if (own && CommitmentReconciler.candidates(rows.filterNot(CommitmentOwnWords::of), thread).isNotEmpty())
            work.save { CommitmentOwnWords.later(it, thread) }
        if (open.isEmpty()) return
        val answer = work.ask(CommitmentReconciler.prompt(open, thread), own)
        val allowed = work.states.load().settings.autoUpdate
        work.write { current ->
            val automatic = allowed && !CommitmentTrust.careful(current)
            CommitmentMerge.replace(current, open) { same ->
                CommitmentReconciler.apply(same, thread, answer, automatic, work.ports.now())
            }
        }
    }

    /** Asked in groups; a sentence the answer left out is asked alone, and not without end. */
    suspend fun details() {
        repeat(DETAIL_ROUNDS) {
            val own = work.ports.ownWordsOnly
            val open = work.register.load()
                .filter { it.status == PromiseStatus.OPEN && (!own || CommitmentOwnWords.of(it)) }
            val missing = open.filter { it.track?.detailed != true }.map { it to patience.used("details", it.id) }
            val asked = missing.filter { it.second == 0 }.take(CommitmentDetails.BATCH)
                .ifEmpty { missing.filter { it.second < CommitmentPatience.MOST }.take(1) }.map { it.first }
            if (asked.isEmpty()) return
            val others = open.filter { it !in asked }.take(CommitmentReconciler.MAX_OPEN)
            val outcome = work.attempt {
                val answer = work.ask(CommitmentDetails.prompt(asked, others), own)
                work.write { current ->
                    CommitmentMerge.replace(current, asked) { same -> CommitmentDetails.apply(same, current, answer) }
                }
            }
            if (outcome == CommitmentWork.Outcome.UNAVAILABLE) return
            asked.forEach { patience.use("details", it.id) }
        }
    }
}
