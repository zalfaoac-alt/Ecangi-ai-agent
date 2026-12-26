package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONArray
import org.json.JSONObject

/**
 * The files of a conversation stay with it. Owner's phone, 26 Dec 2026: one message after he attached a PDF Eagle said
 * no file had arrived, because only the words of earlier messages were sent on. Now each earlier message also carries
 * the exact names of its files, so a follow-up question can open them again.
 */
internal object ChatFiles {
    private const val RECENT = 10
    private const val OLDER = 6
    const val KEPT = RECENT + OLDER

    /** The names of the files that travelled with a message, then its words: long words are cut later, names never. */
    fun text(message: ChatMessage): String {
        val attached = listOfNotNull(message.attachment)
        if (attached.isEmpty() && message.outputs.isEmpty()) return message.content
        val note = JSONObject()
        if (attached.isNotEmpty()) note.put("attached_by_owner", JSONArray(attached))
        if (message.outputs.isNotEmpty()) note.put("saved_by_eagle", JSONArray(message.outputs))
        val pictures = (attached + message.outputs).filter(FilePickerHelper::isImage)
        if (pictures.isNotEmpty()) note.put("pictures", JSONArray(pictures))
        return "[Files of this conversation, added by the app: " + note + ". They are still here: " +
            "when a later request concerns one, open it with read_document and this exact name (a saved file as " +
            "created/name); never say it is missing before trying. A picture must be attached again to be looked at.]\n\n" + message.content
    }

    /** What the model is reminded of: the latest messages, and before them the older ones that brought a file. */
    fun recent(messages: List<ChatMessage>): List<ChatMessage> {
        val latest = messages.takeLast(RECENT)
        val older = messages.dropLast(RECENT).filter { it.attachment != null || it.outputs.isNotEmpty() }
        return older.takeLast(OLDER) + latest
    }
}
