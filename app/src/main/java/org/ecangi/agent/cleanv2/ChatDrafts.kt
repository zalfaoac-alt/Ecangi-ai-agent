package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.cleanv2.voice.DictatedWords
import org.ecangi.agent.cleanv2.voice.VoiceSettings
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONObject
import java.io.File

/**
 * Words he typed and did not send stay with their chat: through a visit to another chat, a new one, and closing Eagle.
 * Sealed with the phone's key like the chats themselves; a temporary chat is never written here.
 */
internal class ChatDrafts(
    private val load: () -> String?, private val save: (String) -> Unit,
    /** Dictated words he does not want stored are left out (VOI-15). */
    private val storable: (String) -> String = { it }
) {
    constructor(context: Context) : this(
        { DeviceKey.init(context); var found: String? = null; SecureJson.read(file(context)) { found = it }; found },
        { SecureJson.write(file(context), it) },
        { DictatedWords.current.forStorage(it, VoiceSettings.keepsDrafts(context)) })

    private val drafts: LinkedHashMap<String, String> by lazy {
        val kept = LinkedHashMap<String, String>()
        val all = runCatching { load()?.let(::JSONObject) }.getOrNull()
        all?.keys()?.forEach { kept[it] = all.getString(it) }
        kept
    }

    /** False after a write that failed: the next one is tried again even when the words did not change. */
    private var stored = true

    @Synchronized fun of(chat: String): String = drafts[chat].orEmpty()

    /**
     * True when the words are on the phone. An unreadable key means the draft lives only until Eagle closes, and the
     * screen says so; it is never written unsealed. A draft is stored whole, whatever its length.
     */
    @Synchronized fun keep(chat: String, box: String): Boolean {
        val words = storable(box)
        if (stored && of(chat) == words) return true
        drafts.remove(chat)
        if (words.isNotBlank()) drafts[chat] = words
        while (drafts.size > MAX_CHATS) drafts.remove(drafts.keys.first())
        stored = runCatching { save(JSONObject(drafts as Map<*, *>).toString()) }.isSuccess
        return stored
    }

    companion object {
        const val MAX_CHATS = 500
        /** Written when his fingers rest, not at every letter. */
        const val REST_MS = 400L
        const val FILE = "chat_drafts.json"
        private fun file(context: Context) = File(context.filesDir, FILE)
    }
}
