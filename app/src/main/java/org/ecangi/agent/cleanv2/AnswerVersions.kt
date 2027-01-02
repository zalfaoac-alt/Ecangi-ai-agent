package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage

/**
 * CHT-13: the answers given to one question, one after the other ("answer again"), are its versions. All of them stay
 * in the saved conversation in the order they came; the screen shows one at a time and lets him step between them.
 */
internal object AnswerVersions {
    /** [number] of [count]; [first] is the time of the oldest version, which names the group. */
    data class Place(val first: Long, val number: Int, val count: Int)

    /** The groups of answers without a question between them, as positions in [messages]. */
    private fun groups(messages: List<ChatMessage>): List<List<Int>> {
        val all = mutableListOf<MutableList<Int>>()
        messages.forEachIndexed { index, message ->
            // Word of running work is no version of an answer: it neither hides one nor is hidden by one.
            if (message.role == "user" || message.progress != null) return@forEachIndexed
            if (all.lastOrNull()?.last() == index - 1) all.last() += index else all += mutableListOf(index)
        }
        return all
    }

    /** The conversation with one version of each answer: the one in [chosen], else the newest. */
    fun shown(messages: List<ChatMessage>, chosen: Map<Long, Int>): List<ChatMessage> {
        val hidden = groups(messages).flatMap { group ->
            val number = chosen[messages[group.first()].timestamp] ?: group.size
            group - group[(number - 1).coerceIn(group.indices)]
        }.toSet()
        return if (hidden.isEmpty()) messages else messages.filterIndexed { index, _ -> index !in hidden }
    }

    /** Where [message] stands among its versions, or null when it is the only answer. */
    fun place(messages: List<ChatMessage>, message: ChatMessage): Place? {
        val group = groups(messages).firstOrNull { all -> all.size > 1 && all.any { messages[it] == message } } ?:
            return null
        return Place(messages[group.first()].timestamp, group.indexOfFirst { messages[it] == message } + 1, group.size)
    }

    /** What the next question builds on: the versions he sees, and any other answer that saved a file. */
    fun context(messages: List<ChatMessage>, chosen: Map<Long, Int>): List<ChatMessage> {
        val seen = shown(messages, chosen)
        return if (seen.size == messages.size) messages else messages.filter { it in seen || it.outputs.isNotEmpty() }
    }
}
