package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.cleanv2.ChatSession
import java.time.Duration

/** What the owner himself wrote to Eagle since the last look. Temporary chats are never saved, so never read. */
internal object CommitmentChats {
    val ACCOUNT: String = CommitmentReader.digest("eagle:chats")
    private const val PER_ROUND = 60
    private const val SESSIONS_PER_ROUND = 6
    private const val PIECES = 6

    /** One of his messages in passages, and how many of them were read in earlier rounds. */
    private class Note(
        val session: ChatSession, val at: Long, val id: String, val passages: List<String>, val done: Int
    ) {
        val key: String get() = CommitmentReader.digest(session.id + "/" + id)
        val next: Int get() = minOf(done + PIECES, passages.size)
    }

    fun read(sessions: List<ChatSession>, state: CommitmentState, now: Long): CommitmentPorts.Texts {
        val first = now - Duration.ofDays(state.settings.backfillDays.toLong()).toMillis()
        // A past chosen deeper later is read as well; what is already known is not added twice.
        val restart = state.chatsTo == 0L || first < state.chatsFrom
        val from = if (restart) first else state.chatsTo
        val open = sessions.filterNot { it.trashed }.flatMap { notes(it, from, now, state.chatsRead) }
            .filter { it.done < it.passages.size }.sortedBy { it.at }
        // A round reads a few conversations whole-heartedly instead of starting many it cannot finish.
        val sessionsNow = open.map { it.session.id }.distinct().take(SESSIONS_PER_ROUND).toSet()
        val taken = open.take(PER_ROUND).takeWhile { it.session.id in sessionsNow }
        val threads = taken.groupBy { it.session }.map { (session, notes) ->
            SourceThread(CommitmentChannel.CHAT, session.id, ACCOUNT, session.title, "", notes.flatMap(::texts))
        }
        // Everything before the first note that is not finished is behind; what was read after it is remembered.
        val waiting = open.drop(taken.size) + taken.filter { it.next < it.passages.size }
        val reached = waiting.minOfOrNull { it.at - 1 } ?: now
        val read = state.chatsRead + taken.associate { it.key to it.next.toString() }
        val after = sessions.flatMap { notes(it, reached, now, read) }.map { it.key }.toSet()
        val outcome = if (waiting.isEmpty()) SourceOutcome.OK else SourceOutcome.PARTIAL
        return CommitmentPorts.Texts(threads, SourceReport(outcome, now, taken.size), state.copy(chatsTo = reached,
            chatsFrom = if (restart) first else state.chatsFrom,
            chatsKnown = if (restart) 0 else state.chatsKnown, chatsRead = read.filterKeys(after::contains)))
    }

    private fun notes(session: ChatSession, from: Long, now: Long, read: Map<String, String>): List<Note> {
        val same = mutableMapOf<Long, Int>()
        return session.messages.filter { it.role == "user" && it.content.isNotBlank() }.map { message ->
            // Two notes of one moment are two notes.
            val twin = same.merge(message.timestamp, 1, Int::plus)!! - 1
            message to "chat-${message.timestamp}" + if (twin == 0) "" else "-m$twin"
        }.filter { (message, _) -> message.timestamp in from + 1..now }.map { (message, id) ->
            val done = read[CommitmentReader.digest(session.id + "/" + id)]?.toIntOrNull() ?: 0
            Note(session, message.timestamp, id, CommitmentFiles.passages(message.content), done)
        }
    }

    private fun texts(note: Note): List<SourceText> = (note.done until note.next).map { index ->
        SourceText(note.id + if (index == 0) "" else "-${index + 1}", note.at, true, note.passages[index])
    }
}
