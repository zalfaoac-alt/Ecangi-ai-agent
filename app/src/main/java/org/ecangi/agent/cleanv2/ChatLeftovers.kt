package org.ecangi.agent.cleanv2

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.ecangi.agent.iaaa.deepmemory.ArchiveHolder
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.json.JSONArray
import org.json.JSONObject

/**
 * CHT-07: what was made out of a deleted chat (its summary, its search rows) and has not been dropped yet. It is written
 * down before the chat is deleted and crossed out only when it is really gone, so a failure is known, shown and tried
 * again, also after Eagle was closed in between. Only ids and message times are kept here, never words.
 */
internal class ChatLeftovers(private val load: () -> String?, private val save: (String) -> Boolean) {
    constructor(context: Context) : this({ prefs(context).getString(KEY, null) }, { prefs(context).edit().putString(KEY, it).commit() })

    data class Rest(val chat: String, val times: Set<String>)

    fun all(): List<Rest> = runCatching {
        val rows = JSONArray(load() ?: "[]")
        (0 until rows.length()).map { rows.getJSONObject(it) }.map { row ->
            val times = row.getJSONArray("times")
            Rest(row.getString("chat"), (0 until times.length()).mapTo(LinkedHashSet()) { times.getString(it) })
        }
    }.getOrDefault(emptyList())

    fun waiting(): Int = all().size

    /** False when it could not be written down; then nothing may be deleted. */
    fun expect(chats: List<ChatSession>): Boolean {
        val coming = chats.map { chat -> Rest(chat.id, chat.everyMessage.mapTo(LinkedHashSet()) { it.timestamp.toString() }) }
        return write(all().filter { old -> coming.none { it.chat == old.chat } } + coming)
    }

    /** Tries each one with [forget] and keeps only those that failed. A chat that is still [stored] was not deleted. */
    fun settle(stored: Set<String>, forget: (Rest) -> Boolean) {
        val before = all()
        val left = before.filter { it.chat !in stored && !forget(it) }
        if (left.size != before.size) write(left)
    }

    private fun write(rows: List<Rest>): Boolean = runCatching {
        save(JSONArray(rows.map { JSONObject().put("chat", it.chat).put("times", JSONArray(it.times)) }).toString())
    }.getOrDefault(false)

    companion object {
        const val PREFS = "eagle_chat_leftovers"
        private const val KEY = "rest"
        private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        /** Drops the summary and the search rows; false when one of them could not go. */
        fun forget(context: Context, rest: Rest): Boolean = listOf(
            runCatching { DeepMemory.summaries(context).remove(rest.times) },
            runCatching { ArchiveHolder.get(context)?.remove(rest.chat) }).all { it.isSuccess }

        /** At every opening of Eagle: what a deletion before could not drop is tried again. */
        fun resume(context: Context) { CoroutineScope(Dispatchers.IO).launch { runCatching { settle(context) } } }

        /** After every deletion too. Not on the main thread. */
        fun settle(context: Context): Unit = synchronized(this) {
            val rests = ChatLeftovers(context)
            if (rests.waiting() == 0) return@synchronized
            val stored = ChatHistoryManager.loadSessions(context).mapTo(HashSet()) { it.id }
            if (!ChatHistoryManager.unreadable) rests.settle(stored) { forget(context, it) }
        }
    }
}
