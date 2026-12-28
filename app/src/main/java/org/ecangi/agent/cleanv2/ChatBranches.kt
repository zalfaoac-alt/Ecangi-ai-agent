package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage

/**
 * A part of a chat he left behind by editing one of his messages: the old message with everything that followed it.
 * [after] is the time of the message before it (0 when the chat began there), so it is found again wherever it is.
 */
data class ChatBranch(val after: Long, val messages: List<ChatMessage>)

/**
 * Editing a sent message starts the chat again from that message, and nothing is lost: the earlier wording and its
 * answers become another version he can step back to. [ChatSession.messages] is always the version on screen.
 */
internal object ChatBranches {
    data class Thread(val messages: List<ChatMessage>, val branches: List<ChatBranch>)

    private fun keyAt(messages: List<ChatMessage>, index: Int): Long = messages.getOrNull(index - 1)?.timestamp ?: 0L

    /** Where his message of this [time] stands, or null when it is not on screen. */
    fun indexOf(messages: List<ChatMessage>, time: Long?): Int? =
        messages.indexOfFirst { it.role == "user" && it.timestamp == time }.takeIf { it >= 0 }

    /** The message at [index] and all after it are set aside; [next] takes their place. */
    fun edited(thread: Thread, index: Int, next: ChatMessage): Thread = Thread(thread.messages.take(index) + next,
        thread.branches + ChatBranch(keyAt(thread.messages, index), thread.messages.drop(index)))

    private fun versions(thread: Thread, key: Long, live: List<ChatMessage>): List<ChatBranch> =
        (thread.branches.filter { it.after == key && it.messages.isNotEmpty() } + ChatBranch(key, live))
            .sortedBy { it.messages.first().timestamp }

    /** Which version of his [message] is on screen, or null when he never edited it. */
    fun place(thread: Thread, message: ChatMessage): AnswerVersions.Place? {
        val index = thread.messages.indexOf(message)
        if (index < 0 || message.role != "user") return null
        val key = keyAt(thread.messages, index)
        val live = thread.messages.drop(index)
        return versions(thread, key, live).takeIf { it.size > 1 }
            ?.let { all -> AnswerVersions.Place(key, all.indexOfFirst { it.messages == live } + 1, all.size) }
    }

    /** Puts version [number] at this place on screen, and keeps the one that was there. */
    fun show(thread: Thread, key: Long, number: Int): Thread {
        val index = if (key == 0L) 0 else thread.messages.indexOfFirst { it.timestamp == key } + 1
        val live = thread.messages.drop(index)
        if (live.isEmpty() || key != 0L && index == 0) return thread
        val chosen = versions(thread, key, live).getOrNull(number - 1)
        return if (chosen == null || chosen.messages == live) thread
            else Thread(thread.messages.take(index) + chosen.messages, thread.branches - chosen + ChatBranch(key, live))
    }

    /**
     * Two copies of the same chat: every version either of them holds, none twice, none that is wholly on screen. One
     * that shares his question but goes on differently is a version of its own.
     */
    fun join(messages: List<ChatMessage>, mine: List<ChatBranch>, other: List<ChatBranch>,
             identity: (ChatMessage) -> ChatMessage = { it }): List<ChatBranch> {
        // Never collapse distinct local versions merely because a portable copy omits local-only metadata.
        val kept = mine.distinct().toMutableList()
        val seen = kept.mapTo(HashSet()) { branch -> branch.after to branch.messages.map(identity) }
        val present = messages.map(identity)
        other.forEach { branch ->
            if (branch.messages.isEmpty()) return@forEach
            val from = if (branch.after == 0L) 0 else
                messages.indices.filter { messages[it].timestamp == branch.after }.singleOrNull()?.plus(1)
            val words = branch.messages.map(identity)
            val whole = from != null && present.drop(from).take(words.size) == words
            if (!whole && seen.add(branch.after to words)) kept += branch
        }
        return kept
    }
}
