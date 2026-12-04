package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Only the last 10 messages of a conversation go to the model; what came before is kept as a rolling summary
 * (the "recursive summary" of MemGPT/Letta, Apache-2.0), updated every few messages, so a long conversation
 * does not forget its beginning. The messages themselves stay in the chat history untouched.
 */
class SessionSummaries(private val file: File) {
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

    @Synchronized fun get(key: String): Summary? = read().optJSONObject(key)?.let { Summary(it.optInt("covered"), it.optString("text")) }

    @Synchronized fun needsUpdate(key: String, olderCount: Int): Boolean = olderCount - (get(key)?.covered ?: 0) >= STEP

    @Synchronized fun put(key: String, covered: Int, text: String) {
        val all = read()
        all.put(key, JSONObject().put("covered", covered).put("text", text.trim().take(MAX_CHARS)))
        write(all)
    }

    @Synchronized fun toJson(): JSONObject = read()

    /** Keeps, for each conversation, the summary that covers more messages. */
    @Synchronized fun mergeFrom(other: JSONObject): Int {
        val all = read()
        var changed = 0
        other.keys().forEach { key ->
            val incoming = other.optJSONObject(key) ?: return@forEach
            val mine = all.optJSONObject(key)
            if (mine == null || incoming.optInt("covered") > mine.optInt("covered")) { all.put(key, incoming); changed++ }
        }
        if (changed > 0) write(all)
        return changed
    }

    /** Set when the summaries file could not be opened (then nothing may be backed up over a good copy). */
    @Volatile var damaged = false
        private set

    @Synchronized internal fun <T> lockedForRestore(block: () -> T): T = block()

    private fun read(): JSONObject {
        var out = JSONObject()
        damaged = runCatching {
            if (file.name == "summaries.json" && file.parentFile?.name == "deepmemory")
                MemoryRestoreJournal.requireNoPending(file.parentFile!!.parentFile!!)
            SecureJson.read(file) { out = JSONObject(it) }
        }.isFailure
        return out
    }

    private fun write(all: JSONObject) {
        if (damaged) return   // never overwrite summaries that could not be read
        runCatching { SecureJson.write(file, all.toString()) }
    }
}
