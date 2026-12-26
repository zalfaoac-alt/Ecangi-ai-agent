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

    @Synchronized fun of(chat: String): String = drafts[chat].orEmpty()

    /** An unreadable key only means the draft lives until Eagle closes; it is never written unsealed. */
    @Synchronized fun keep(chat: String, box: String) {
        val words = storable(box)
        if (of(chat) == words) return
        drafts.remove(chat)
        if (words.isNotBlank()) drafts[chat] = words.take(MAX_LENGTH)
        while (drafts.size > MAX_CHATS) drafts.remove(drafts.keys.first())
        runCatching { save(JSONObject(drafts as Map<*, *>).toString()) }
    }

    companion object {
        const val MAX_CHATS = 50
        /** Written when his fingers rest, not at every letter. */
        const val REST_MS = 400L
        private const val MAX_LENGTH = 20_000
        const val FILE = "chat_drafts.json"
        private fun file(context: Context) = File(context.filesDir, FILE)
    }
}
