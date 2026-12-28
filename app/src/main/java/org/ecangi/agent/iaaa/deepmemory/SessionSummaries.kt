package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import org.ecangi.agent.cleanv2.components.ChatMessage

/**
 * Only the last 10 messages of a conversation go to the model; what came before is kept as a rolling summary
 * (the "recursive summary" of MemGPT/Letta, Apache-2.0), updated every few messages, so a long conversation
 * does not forget its beginning. The messages themselves stay in the chat history untouched.
 */
class SessionSummaries(private val file: File, private val beforeWrite: () -> Unit = {}) {
    private val lock = org.ecangi.agent.iaaa.StorageRecovery.lockOf(file)
    data class Summary(val covered: Int, val text: String)

    companion object {
        const val STEP = 4
        const val MAX_CHARS = 2500

        fun messages(previous: String?, newer: List<Pair<String, String>>): JSONArray {
            val lines = newer.joinToString("\n") { (role, text) -> (if (role == "user") "Owner: " else "Assistant: ") + text.take(1200) }
            val system = "You keep a running summary of one long conversation between the owner and his assistant. " +
                "Merge the earlier summary with the new messages into one summary of at most 250 words, in the " +
                "conversation's language: what the owner asked and decided, facts and numbers that were settled, open " +
                "questions. Keep names, dates and figures exactly. Plain text only."
            val user = "Earlier summary: ${previous ?: "(none)"}\n\nNew messages:\n$lines"
            return JSONArray().put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user))
        }
    }

    /** C4-AUD-08: a summary is read with its secrets masked, also one stored before the secret rule existed. */
    fun get(key: String): Summary? = synchronized(lock) {
        read().optJSONObject(key)?.let { Summary(it.optInt("covered"), BackupSecretValues.text(it.optString("text"))) }
    }

    /** Legacy timestamp/window summaries are retained but are never offered as verified context. */
    fun getVerified(key: String, messages: List<ChatMessage>): Summary? = synchronized(lock) {
        read().optJSONObject(key)?.takeIf { ConversationIdentity.verified(it, messages) }
            ?.let { Summary(it.optInt("covered"), BackupSecretValues.text(it.optString("text"))) }
    }

    fun needsUpdate(key: String, olderCount: Int): Boolean = synchronized(lock) {
        olderCount - (get(key)?.covered ?: 0) >= STEP
    }

    fun put(key: String, covered: Int, text: String, prefix: String? = null,
            messages: List<ChatMessage>? = null) = synchronized(lock) {
        val all = read()
        val previous = all.optJSONObject(key)
        if (prefix != null && previous?.opt("prefix") is String &&
            previous.optInt("covered") >= covered &&
            (messages == null || ConversationIdentity.verified(previous, messages))) return@synchronized
        // C4-AUD-02: a summary is written by the model from the conversation; a secret in it is never kept.
        all.put(key, JSONObject().put("covered", covered).put("text", BackupSecretValues.text(text.trim()).take(MAX_CHARS))
            .apply { if (prefix != null) put("prefix", prefix) })
        write(all)
        Unit
    }

    /** A chat was deleted or went another way: what was summed up from it is dropped. */
    fun remove(keys: Set<String>) = synchronized(lock) {
        val all = read()
        val held = keys.filter(all::has)
        held.forEach(all::remove)
        // Gone only when it is really written so; otherwise the caller keeps it on the list of what is left.
        if (damaged || held.isNotEmpty() && !write(all)) throw SecureJson.Damaged("summaries could not be changed")
    }

    fun toJson(): JSONObject = synchronized(lock) { read() }

    /** Keeps, for each conversation, the summary that covers more messages. */
    fun mergeFrom(other: JSONObject): Int = synchronized(lock) {
        val all = read()
        var changed = 0
        other.keys().forEach { key ->
            val incoming = other.optJSONObject(key) ?: return@forEach
            val mine = all.optJSONObject(key)
            // C4-AUD-08: a restored summary is stored with its secrets masked, as a summary written on this phone is.
            if (mine == null || incoming.optInt("covered") > mine.optInt("covered")) {
                all.put(key, JSONObject().put("covered", incoming.optInt("covered")).put("text", BackupSecretValues.text(incoming.optString("text")))
                    .apply { (incoming.opt("prefix") as? String)?.let { put("prefix", it) } })
                changed++
            }
        }
        if (damaged || changed > 0 && !write(all)) throw SecureJson.Damaged("summary restore not saved")
        changed
    }

    /** Set when the summaries file could not be opened (then nothing may be backed up over a good copy). */
    @Volatile var damaged = false
        private set

    private fun read(): JSONObject {
        var out = JSONObject()
        damaged = runCatching { SecureJson.read(file) { out = JSONObject(it) } }.isFailure
        return out
    }

    private fun write(all: JSONObject): Boolean =
        !damaged && runCatching { beforeWrite(); SecureJson.write(file, all.toString()) }.isSuccess
}
