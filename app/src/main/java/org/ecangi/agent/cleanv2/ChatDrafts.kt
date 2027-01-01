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
    private val storable: (String) -> String = { it },
    private val sharedLock: Any = fixtureLock
) {
    constructor(context: Context) : this(
        { DeviceKey.init(context); var found: String? = null; SecureJson.read(file(context)) { found = it }; found },
        { SecureJson.write(file(context), it) },
        { DictatedWords.current.forStorage(it, VoiceSettings.keepsDrafts(context)) },
        org.ecangi.agent.iaaa.StorageRecovery.lockOf(file(context)))

    private val drafts = LinkedHashMap<String, String>()
    private val durable = LinkedHashMap<String, String>()
    private data class Pending(val words: String, val basis: String, val basisKnown: Boolean)
    private val pending = LinkedHashMap<String, Pending>()
    private var loaded = false

    private fun change(target: LinkedHashMap<String, String>, chat: String, words: String) {
        target.remove(chat)
        if (words.isNotBlank()) target[chat] = words
        while (target.size > MAX_CHATS) target.remove(target.keys.first())
    }

    private fun showPending() {
        drafts.clear()
        drafts.putAll(durable)
        pending.forEach { (chat, edit) -> change(drafts, chat, edit.words) }
    }

    /** Read again under the file-wide lock: another open screen may have saved a different draft. */
    private fun recover(): Boolean {
        val kept = runCatching {
            val all = load()?.let(::JSONObject)
            LinkedHashMap<String, String>().also { map -> all?.keys()?.forEach { map[it] = all.getString(it) } }
        }.getOrElse { return false }
        durable.clear()
        durable.putAll(kept)
        loaded = true
        showPending()
        return true
    }

    /** Everything he typed and did not send, in every chat; false when it could not be taken off the phone. */
    fun clear(): Boolean = synchronized(sharedLock) {
        pending.clear()
        runCatching { load() }   // prepares the phone's key; what cannot be read is cleared all the same
        runCatching { save("{}") }.isSuccess && recover()
    }

    fun of(chat: String): String = synchronized(sharedLock) {
        recover()
        drafts[chat].orEmpty()
    }

    /**
     * True only when the words are on the phone. Retain unacknowledged changes, and never replace a newer
     * durable draft from another screen just because saving a different conversation retries an older change.
     */
    fun keep(chat: String, box: String): Boolean = synchronized(sharedLock) {
        val words = storable(box)
        val readable = recover()
        val before = pending[chat]
        pending.remove(chat)
        pending[chat] = Pending(words, if (readable) durable[chat].orEmpty() else before?.basis ?: durable[chat].orEmpty(),
            readable || before?.basisKnown == true || loaded)
        if (!readable) {
            change(drafts, chat, words)
            return@synchronized false
        }
        val next = LinkedHashMap(durable)
        val applied = pending.filter { (id, edit) ->
            id == chat || durable[id].orEmpty() == edit.words ||
                if (edit.basisKnown) durable[id].orEmpty() == edit.basis else durable[id].isNullOrEmpty()
        }
        applied.forEach { (id, edit) -> change(next, id, edit.words) }
        val saved = next == durable || runCatching { save(JSONObject(next as Map<*, *>).toString()) }.isSuccess
        if (saved) {
            durable.clear()
            durable.putAll(next)
            applied.keys.forEach(pending::remove)
        }
        showPending()
        saved && pending.isEmpty()
    }

    companion object {
        private val fixtureLock = Any()
        const val MAX_CHATS = 500
        /** Written when his fingers rest, not at every letter. */
        const val REST_MS = 400L
        const val FILE = "chat_drafts.json"
        private fun file(context: Context) = File(context.filesDir, FILE)
    }
}
