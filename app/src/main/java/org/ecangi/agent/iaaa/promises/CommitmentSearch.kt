package org.ecangi.agent.iaaa.promises

/** Reads the owner's allowed sources, finds commitments in them and compares open ones with what came later. */
internal class CommitmentSearch(private val work: CommitmentWork) {
    private companion object { const val DETAIL_ROUNDS = 3 }

    suspend fun search(state: CommitmentState) {
        val settings = state.settings
        if (settings.allows(CommitmentSource.GMAIL)) searchMail(state)
        if (settings.allows(CommitmentSource.CHATS)) {
            work.ports.chats(work.states.load()).let { take(CommitmentSource.CHATS, it) }
        }
        if (settings.allows(CommitmentSource.FILES)) {
            work.ports.files(work.states.load()).let { take(CommitmentSource.FILES, it) }
        }
    }

    private suspend fun searchMail(state: CommitmentState) {
        val mail = work.ports.mail(state)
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
        val missed = CommitmentTurns(work, ::compare).all(mail.threads)
        val outcome = if (missed.isEmpty()) mail.report else mail.report.copy(outcome = SourceOutcome.PARTIAL)
        work.save { current ->
            // What was compared is remembered; what was missed is searched again, so a busy day always moves forward.
            val threads = mail.state.threads.filterKeys { it.substringAfterLast('/') !in missed }
            current.copy(mail = if (missed.isEmpty()) mail.state.mail else current.mail, threads = threads,
                reports = current.reports + (CommitmentSource.GMAIL to outcome))
        }
    }

    private suspend fun take(source: CommitmentSource, read: CommitmentPorts.Texts) {
        val understood = CommitmentTurns(work, ::understand).all(read.threads).isEmpty()
        val report = if (understood) read.report else read.report.copy(outcome = SourceOutcome.PARTIAL)
        work.save { current ->
            val progress = if (understood) read.state else current
            current.copy(chatsTo = progress.chatsTo, chatsFrom = progress.chatsFrom, files = progress.files,
                reports = current.reports + (source to report))
        }
    }

    suspend fun understand(thread: SourceThread) {
        val lessons = if (work.states.load().settings.learn) work.ports.lessons() else ""
        val answer = work.ask(CommitmentReader.prompt(thread, lessons))
        val found = CommitmentReader.records(thread, answer, work.ports.now())
        // Compared before the new ones are added, so a message never closes a commitment it creates.
        if (thread.channel != CommitmentChannel.FILE) compare(thread)
        work.write { rows -> CommitmentMerge.add(rows, found) }
    }

    private suspend fun compare(thread: SourceThread) {
        val open = CommitmentReconciler.candidates(work.register.load(), thread)
        if (open.isEmpty()) return
        val answer = work.ask(CommitmentReconciler.prompt(open, thread))
        val allowed = work.states.load().settings.autoUpdate
        work.write { rows ->
            val automatic = allowed && !CommitmentTrust.careful(rows)
            CommitmentMerge.replace(rows, open) { same ->
                CommitmentReconciler.apply(same, thread, answer, automatic, work.ports.now())
            }
        }
    }

    suspend fun details() {
        repeat(DETAIL_ROUNDS) {
            val rows = work.register.load()
            val open = rows.filter { it.status == PromiseStatus.OPEN }
            val asked = open.filter { it.track?.detailed != true }.take(CommitmentDetails.BATCH)
            if (asked.isEmpty()) return
            val others = open.filter { it !in asked }.take(CommitmentReconciler.MAX_OPEN)
            val answer = work.ask(CommitmentDetails.prompt(asked, others))
            work.write { current ->
                CommitmentMerge.replace(current, asked) { same -> CommitmentDetails.apply(same, current, answer) }
            }
        }
    }
}
