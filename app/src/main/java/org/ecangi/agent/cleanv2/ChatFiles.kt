package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.ReceiptMarks
import org.json.JSONArray
import org.json.JSONObject

/**
 * The files of a conversation stay with it. Owner's phone, 26 Dec 2026: one message after he attached a PDF Eagle said
 * no file had arrived, because only the words of earlier messages were sent on. Now each earlier message also carries
 * the exact names of its files, so a follow-up question can open them again.
 */
internal object ChatFiles {
    private const val RECENT = 10
    /** Short messages cost little, so more than the last ten go along while they stay within this many characters. */
    private const val FARTHEST = 40
    private const val WINDOW_CHARS = 16_000
    private const val OLDER = 6
    const val KEPT = FARTHEST + OLDER
    /** One earlier message: the last exchanges nearly whole, older ones shorter. */
    private const val LATEST = 4
    private const val LATEST_CHARS = 16_000
    private const val EARLIER_CHARS = 4_000
    private const val HEAD_PART = 0.75

    /** The names of the files that travelled with a message, then its words: long words are cut later, names never. */
    fun text(message: ChatMessage): String {
        val attached = message.attachments
        if (attached.isEmpty() && message.outputs.isEmpty()) return message.content
        val note = JSONObject()
        if (attached.isNotEmpty()) note.put("attached_by_owner", JSONArray(attached))
        if (message.outputs.isNotEmpty()) note.put("saved_by_eagle", JSONArray(message.outputs))
        val pictures = (attached + message.outputs).filter(FilePickerHelper::isImage)
        if (pictures.isNotEmpty()) note.put("pictures", JSONArray(pictures))
        return "[Files of this conversation, added by the app: " + note + ". They are still here: " +
            "when a later request concerns one, open it with read_document and its exact listed reference, " +
            "including created/ or agent_outputs/ when present. Never guess if a historic bare name is ambiguous. " +
            "Never say it is missing before trying. A picture must be attached again to be looked at.]\n\n" + message.content
    }

    /** What the model is reminded of: the latest messages, and before them the older ones that brought a file. */
    fun recent(messages: List<ChatMessage>): List<ChatMessage> {
        var chars = 0
        val near = messages.asReversed().withIndex().takeWhile { (i, m) ->
            chars += m.content.length
            i < RECENT || (i < FARTHEST && chars <= WINDOW_CHARS)
        }.size
        val latest = messages.takeLast(near)
        val older = messages.dropLast(near).filter { it.attachments.isNotEmpty() || it.outputs.isNotEmpty() }
        return older.takeLast(OLDER) + latest
    }

    /** The earlier messages, oldest first, as they are sent with the next request. */
    fun reminded(earlier: List<Pair<String, String>>): List<Pair<String, String>> = earlier.takeLast(KEPT).let { kept ->
        kept.mapIndexed { i, (role, text) -> role to words(ReceiptMarks.strip(text), kept.lastIndex - i) }
    }

    /**
     * An earlier message as the model reads it; [fromEnd] 0 is the newest. What does not fit is left out of its middle
     * and said, so the model never takes a part for the whole or answers about words it was not given.
     */
    internal fun words(text: String, fromEnd: Int): String {
        val limit = if (fromEnd < LATEST) LATEST_CHARS else EARLIER_CHARS
        if (text.length <= limit) return text
        val head = text.take((limit * HEAD_PART).toInt()).dropLastWhile(Char::isHighSurrogate)
        val tail = text.takeLast(limit - head.length).dropWhile(Char::isLowSurrogate)
        return "$head\n[… ${text.length - head.length - tail.length} characters of this message are not shown here. If the " +
            "answer depends on them, say so and ask for that part; never guess it …]\n$tail"
    }
}
