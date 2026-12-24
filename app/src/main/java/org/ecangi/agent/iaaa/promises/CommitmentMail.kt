package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import java.time.Duration

/** Searches the owner's mailboxes by stretches of time, a little in each round, and remembers exactly how far. */
internal class CommitmentMail(private val scan: suspend (PromiseSweep) -> Found) {
    /** One finished scan. [whole] is false when that stretch holds more mail than one scan reads. */
    data class Found(val account: String?, val added: Int, val whole: Boolean, val partial: Boolean)

    private class Round(val state: CommitmentState) {
        val threads = mutableListOf<SourceThread>()
        var added = 0
        var partial = false
    }

    /** [standby] is the other route to the same Gmail, asked for only when one of [accounts] could not be read. */
    suspend fun read(state: CommitmentState, accounts: List<String?>, now: Long,
                     standby: () -> List<String?> = { emptyList() }): CommitmentPorts.Mail {
        val round = Round(state)
        var next = state
        var failed = 0
        for (account in accounts) {
            val updated = mailbox(round, next, account, now)
            if (updated == null) failed++ else next = updated
        }
        val none = failed == accounts.size
        if (failed > 0) for (account in standby()) mailbox(round, next, account, now)?.let { next = it; failed-- }
        val outcome = when {
            // Only work or excluded mailboxes are linked: none may be read without him.
            accounts.isEmpty() -> SourceOutcome.UNAVAILABLE
            none && next === state -> SourceOutcome.FAILED
            failed > 0 || round.partial -> SourceOutcome.PARTIAL
            else -> SourceOutcome.OK
        }
        return CommitmentPorts.Mail(round.threads, SourceReport(outcome, now, round.added), next)
    }

    /** Null when nothing in this mailbox could be read; its stretches then stay waiting as they were. */
    private suspend fun mailbox(round: Round, state: CommitmentState, account: String?, now: Long): CommitmentState? {
        val key = CommitmentReader.digest(account.orEmpty())
        val before = state.mail[key]
        val waiting = if (before == null) CommitmentWindows.first(now, state.settings.backfillDays)
            else CommitmentWindows.extend(before.waiting, before.searchedTo, now) +
                CommitmentWindows.deeper(before.from, now, state.settings.backfillDays)
        val oldest = now - Duration.ofDays(state.settings.backfillDays.toLong()).toMillis()
        val from = minOf(before?.from ?: oldest, oldest)
        var left = waiting
        var known = state.threads
        // Gmail's own numbers are the same on both routes: a conversation one of them read is not read again.
        val done = known.mapTo(hashSetOf()) { it.key.substringAfterLast('/') to it.value }
        var read = 0
        for (window in CommitmentWindows.turn(waiting)) {
            val fresh = linkedMapOf<String, String>()
            val seen = mutableListOf<Pair<String, List<PromiseExtraction.Message>>>()
            val found = attempt(PromiseSweep(CommitmentWindows.query(window), account,
                { thread, ids -> known["$key/$thread"] == mark(ids) || thread to mark(ids) in done },
                { thread, messages ->
                    fresh["$key/$thread"] = mark(messages.map { it.id }.toSet())
                    seen += thread to messages
                })) ?: break
            read++
            known = known - fresh.keys + fresh
            round.threads += seen.map { (thread, messages) -> conversation(thread, messages, found.account) }
            round.added += found.added
            if (found.partial || !found.whole) round.partial = true
            left = (if (found.whole) emptyList() else CommitmentWindows.split(window)) + (left - window) +
                (if (found.whole && found.partial) CommitmentWindows.again(window) else emptyList())
        }
        return if (read == 0) null
        else state.copy(threads = known, mail = state.mail + (key to CommitmentState.MailProgress(now, left, from)))
    }

    private suspend fun attempt(sweep: PromiseSweep): Found? = try {
        scan(sweep)
    } catch (stop: CancellationException) {
        throw stop
    } catch (_: IllegalStateException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun mark(ids: Set<String>): String = CommitmentReader.digest(ids.sorted().joinToString(","))

    private fun conversation(
        id: String, messages: List<PromiseExtraction.Message>, scope: String?
    ): SourceThread {
        val texts = messages.filterNot { it.automated }.map { message ->
            // A message whose side was not proven is still context, but never proof of who said it.
            SourceText(message.id, message.sentAt?.toEpochMilli() ?: 0,
                if (message.eligible) message.kind == PromiseKind.OWED_BY_OWNER else null, message.body,
                message.counterpartyAddress)
        }
        val party = messages.filter { it.eligible }.map { it.counterpartyAddress }.distinct().singleOrNull().orEmpty()
        return SourceThread(CommitmentChannel.GMAIL, id, scope.orEmpty(), "", "", texts, party)
    }
}
