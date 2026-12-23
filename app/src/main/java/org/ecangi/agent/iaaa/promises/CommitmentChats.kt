package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.cleanv2.ChatSession
import java.time.Duration

/** What the owner himself wrote to Eagle since the last look. Temporary chats are never saved, so never read. */
internal object CommitmentChats {
    val ACCOUNT: String = CommitmentReader.digest("eagle:chats")
    private const val PER_ROUND = 60
    private const val SESSIONS_PER_ROUND = 6
    private const val LONGEST = 4000

    fun read(sessions: List<ChatSession>, state: CommitmentState, now: Long): CommitmentPorts.Texts {
        val first = now - Duration.ofDays(state.settings.backfillDays.toLong()).toMillis()
        val from = if (state.chatsTo == 0L) first else state.chatsTo
        val written = sessions.filterNot { it.trashed }.flatMap { session ->
            session.messages.filter { it.role == "user" && it.timestamp in from + 1..now && it.content.isNotBlank() }
                .map { session to it }
        }.sortedBy { it.second.timestamp }
        // A round reads a few conversations whole-heartedly instead of starting many it cannot finish.
        val sessionsNow = written.map { it.first.id }.distinct().take(SESSIONS_PER_ROUND).toSet()
        val taken = written.take(PER_ROUND).takeWhile { it.first.id in sessionsNow }
        val threads = taken.groupBy({ it.first }, { it.second }).map { (session, messages) ->
            SourceThread(CommitmentChannel.CHAT, session.id, ACCOUNT, session.title, "", messages.map {
                SourceText("chat-${it.timestamp}", it.timestamp, true, it.content.take(LONGEST))
            }.distinctBy { it.id })
        }
        val reached = if (written.size > taken.size) taken.last().second.timestamp else now
        val outcome = if (written.size > taken.size) SourceOutcome.PARTIAL else SourceOutcome.OK
        return CommitmentPorts.Texts(threads, SourceReport(outcome, now, taken.size), state.copy(chatsTo = reached))
    }
}
