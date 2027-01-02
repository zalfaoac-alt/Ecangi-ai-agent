package org.ecangi.agent.cleanv2

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.ecangi.agent.iaaa.BackgroundTaskController
import org.ecangi.agent.iaaa.deepmemory.ArchiveHolder
import org.ecangi.agent.iaaa.deepmemory.ArchiveIndex
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.ConversationIdentity
import org.ecangi.agent.iaaa.deepmemory.SqlCipherArchive
import org.ecangi.agent.iaaa.library.ResearchLibrary
import org.json.JSONArray
import org.json.JSONObject

/**
 * CHT-07: what was made out of a deleted chat (its summary, its search rows, its background researches) and has not
 * been dropped yet. It is written down before the chat is deleted and crossed out only when it is really gone, so a
 * failure is known, shown and tried again, also after Eagle was closed in between. Only ids and message times are kept
 * here, never words.
 */
internal class ChatLeftovers(private val load: () -> String?, private val save: (String) -> Boolean) {
    constructor(context: Context) : this({ prefs(context).getString(KEY, null) }, { prefs(context).edit().putString(
        KEY, it).commit() })

    /** [tasks]: the background researches it started; each holds its question, what it read and its report. */
    data class Rest(val chat: String, val times: Set<String>, val tasks: Set<String> = emptySet())

    fun all(): List<Rest> = read().orEmpty()

    /** Null when the list cannot be read: then nobody knows what is left, and nothing may be written over it. */
    private fun read(): List<Rest>? = runCatching {
        val rows = JSONArray(load() ?: "[]")
        (0 until rows.length()).map { rows.getJSONObject(it) }.map { row ->
            val times = row.getJSONArray("times")
            val tasks = row.optJSONArray("tasks") ?: JSONArray()
            Rest(row.getString("chat"), (0 until times.length()).mapTo(LinkedHashSet()) { times.getString(it) },
                (0 until tasks.length()).mapTo(LinkedHashSet()) { tasks.getString(it) })
        }
    }.getOrNull()

    val damaged: Boolean get() = read() == null

    /** How many are left; a list that cannot be read counts as one, so it is shown and tried again. */
    fun waiting(): Int = read()?.size ?: 1

    /** False when it could not be written down; then nothing may be deleted. */
    fun expect(chats: List<ChatSession>): Boolean {
        val coming = chats.map { chat ->
            Rest(chat.id, chat.everyMessage.mapTo(LinkedHashSet()) { it.timestamp.toString() },
                chat.everyMessage.mapNotNullTo(LinkedHashSet()) { it.research })
        }
        return write((read() ?: return false).filter { old -> coming.none { it.chat == old.chat } } + coming)
    }

    /** Tries each one with [forget] and keeps only those that failed. A chat that is still [stored] was not deleted. */
    fun settle(stored: Set<String>, forget: (Rest) -> Boolean) {
        val before = read() ?: return
        val left = before.filter { it.chat !in stored && !forget(it) }
        if (left.size != before.size) write(left)
    }

    /**
     * After everything without a chat was dropped by [sweep], a list that could not be read starts again; its text is
     * kept in [aside].
     */
    fun startAgain(aside: (String) -> Boolean, sweep: () -> Boolean) {
        if (damaged && sweep() && aside(runCatching { load() }.getOrNull().orEmpty())) write(emptyList())
    }

    private fun write(rows: List<Rest>): Boolean = runCatching {
        save(JSONArray(rows.map { JSONObject().put("chat", it.chat).put("times", JSONArray(it.times))
            .put("tasks", JSONArray(it.tasks)) }).toString())
    }.getOrDefault(false)

    companion object {
        const val PREFS = "eagle_chat_leftovers"
        private const val KEY = "rest"
        private const val ASIDE = "rest_unreadable"
        private fun prefs(context: Context) =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        /** Drops the summary and the search rows; false when one of them could not go. */
        fun forget(context: Context, rest: Rest): Boolean = listOf(
            runCatching {
                val otherChats = ChatHistoryManager.loadSessions(context).filter { it.id != rest.chat }
                if (ChatHistoryManager.unreadable) error("chat history is unreadable")
                val otherTimes = otherChats.flatMapTo(HashSet()) { it.everyMessage.map { m -> m.timestamp.toString() } }
                val store = DeepMemory.summaries(context)
                val prefix = ConversationIdentity.sessionPrefix(rest.chat)
                val verified = store.toJson().keys().asSequence().filter { it.startsWith(prefix) }.toSet()
                store.remove(verified + (rest.times - otherTimes))
            },
            runCatching { archive(context)?.remove(rest.chat) },
            runCatching { org.ecangi.agent.iaaa.deepmemory.ThreadLedger.of(context).forget(rest.chat) },
            runCatching {
                // A research still running for a deleted chat ends with it: nobody is left to read its report.
                // One that another chat shows too stays with that chat.
                if (rest.tasks.isNotEmpty()) {
                    val others = ChatHistoryManager.loadSessions(context).filter { it.id != rest.chat }
                    if (ChatHistoryManager.unreadable) error("chat history is unreadable")
                    val shared = others.flatMapTo(HashSet()) { chat -> chat.everyMessage.mapNotNull { it.research } }
                    BackgroundTaskController(context).let { all -> (rest.tasks - shared).forEach(all::delete) }
                }
            }).all { it.isSuccess }

        /** Null only when this phone has no archive; one that cannot be opened now is an error, not an empty one. */
        private fun archive(context: Context): ArchiveIndex? =
            ArchiveHolder.get(context) ?: if (SqlCipherArchive.exists(context)) error(
                "the archive cannot be opened now") else null

        /** The list is lost: whatever was made out of a chat that is not [kept] any more goes. */
        private fun sweep(context: Context, kept: List<ChatSession>): Boolean = runCatching {
            val chats = kept.mapTo(HashSet()) { it.id }
            val times = kept.flatMapTo(HashSet()) { chat -> chat.everyMessage.map { it.timestamp.toString() } }
            val prefixes = kept.map { ConversationIdentity.sessionPrefix(it.id) }
            DeepMemory.summaries(context).let { all ->
                all.remove(all.toJson().keys().asSequence().filter { key ->
                    if (key.startsWith("s2:")) prefixes.none { key.startsWith(it) } else key !in times
                }.toSet())
            }
            org.ecangi.agent.iaaa.deepmemory.ThreadLedger.of(context).sweep(chats)
            archive(context)?.let { rows -> (rows.marks().keys - chats).forEach(rows::remove) }
        }.isSuccess

        /** At every opening of Eagle: what a deletion before could not drop is tried again. */
        fun resume(context: Context) { CoroutineScope(Dispatchers.IO).launch { runCatching { settle(context) } } }

        /** After every deletion too. Not on the main thread. */
        fun settle(context: Context): Unit = synchronized(this) {
            val rests = ChatLeftovers(context)
            if (rests.waiting() == 0) return@synchronized
            val chats = ChatHistoryManager.loadSessions(context)
            if (ChatHistoryManager.unreadable) return@synchronized
            rests.startAgain({ prefs(context).edit().putString(ASIDE, it).commit() }) { sweep(context, chats) }
            rests.settle(chats.mapTo(HashSet()) { it.id }) { rest ->
                forget(context, rest) && ChatDrafts(context).keep(rest.chat, "") &&
                    runCatching { ResearchLibrary.of(context).forget(rest.chat, rest.tasks) }.isSuccess
            }
        }
    }
}
