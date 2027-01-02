package org.ecangi.agent.iaaa.progress

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import org.ecangi.agent.iaaa.StrictJson
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject

/**
 * What one long piece of work really did, in the order it did it: the only source of what he is told about it, so a
 * message about progress costs nothing and can state nothing that did not happen. It also holds what he asked for
 * while the work ran ([Order]) and what he was told ([Said]). Sealed, on this phone only, gone with its task.
 */
internal class WorkLog(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    enum class Kind { STARTED, PLANNED, LOOKING, READING, FOUND, CLOSED, BLOCKED, CUT, CHANGED, WRITING }
    enum class Wish { CHANGE, FINISH }

    /** [key] names the thing it is about; the same step of work run again after a cut is written once. */
    data class Event(val at: Long, val kind: Kind, val key: String, val text: String, val major: Boolean = false)
    data class Order(val at: Long, val wish: Wish, val words: String)
    data class Said(val at: Long, val text: String)
    data class State(val events: List<Event> = emptyList(), val orders: List<Order> = emptyList(),
                     val said: Said? = null, val closed: Boolean = false,
                     /**
                      * The earlier record could not be read: what it held is unknown, which is not the same as
                      * nothing.
                      */
                     val lost: Boolean = false,
                     /** The last change could not be written down: it is known only as long as Eagle runs. */
                     val unkept: Boolean = false) {
        val started: Long get() = events.firstOrNull()?.at ?: 0
    }

    private var known: State? = null

    fun state(): State = synchronized(this) { known ?: read().also { known = it } }

    /** True when it is new. The record is a service to him: a phone that cannot keep it never stops the work. */
    fun note(kind: Kind, key: String, text: String = key, major: Boolean = false): Boolean = synchronized(this) {
        val old = state()
        // One part of the work can give several finds; each is written once.
        if (kind in ONCE && old.events.any { it.kind == kind && it.key == key.take(LONGEST) && (kind != Kind.FOUND ||
            it.text == text.take(LONGEST)) })
            return@synchronized false
        val event = Event(now(), kind, key.take(LONGEST), text.take(LONGEST), major)
        keep(old.copy(events = (old.events + event).let(::bounded)))
        true
    }

    /**
     * His own order, every word of it. False when it could not be kept: then he is told, never left to think it was
     * taken.
     */
    fun order(wish: Wish, words: String = ""): Boolean = synchronized(this) {
        val old = state()
        if (old.closed) return@synchronized false
        val next = old.copy(orders = old.orders + Order(now(), wish, words.trim()))
        runCatching { write(next); known = next.copy(unkept = false) }.isSuccess
    }

    fun said(text: String): Said = synchronized(this) {
        Said(now(), text).also { keep(state().copy(said = it)) }
    }

    fun close() = synchronized(this) { keep(state().copy(closed = true)) }

    fun reopen() = synchronized(this) { if (state().closed) keep(state().copy(closed = false)) }

    /** Plans and results count for the whole work; of the passing steps only the latest matter. */
    private fun bounded(all: List<Event>): List<Event> {
        val extra = all.size - MOST
        if (extra <= 0) return all
        val passing = all.withIndex().filter { it.value.kind !in ONCE }.take(extra).map { it.index }.toSet()
        return all.filterIndexed { i, _ -> i !in passing }
    }

    private fun keep(next: State) { known = next.copy(unkept = runCatching { write(next) }.isFailure) }

    private fun write(state: State) {
        file.parentFile?.mkdirs()
        SecureJson.write(file, encode(state))
    }

    private fun read(): State {
        var found: State? = null
        val status = runCatching { SecureJson.readWithStatus(file) { found = decode(it) } }.getOrNull()
        return found ?: State(lost = status != SecureJson.ReadStatus.ABSENT)
    }

    companion object {
        private const val LONGEST = 2000
        private const val MOST = 400
        private val ONCE = setOf(Kind.STARTED, Kind.PLANNED, Kind.FOUND, Kind.CLOSED, Kind.CHANGED, Kind.BLOCKED)
        const val FOLDER = "work-log"
        private val open = ConcurrentHashMap<String, WorkLog>()

        /** One object for each piece of work in the whole app, so an order given on the screen reaches the work. */
        fun of(root: File, id: String): WorkLog {
            require(id.matches(Regex("[A-Za-z0-9-]{1,64}")))
            return File(File(root, FOLDER), "$id.json").let { open.getOrPut(it.path) { WorkLog(it) } }
        }

        fun of(context: android.content.Context, id: String): WorkLog = of(context.noBackupFilesDir, id)

        fun erase(root: File, id: String) {
            val file = File(File(root, FOLDER), "$id.json")
            open.remove(file.path)
            file.delete()
        }

        internal fun encode(s: State): String = JSONObject()
            .put("events", JSONArray(s.events.map { e -> JSONObject().put("at", e.at).put("kind", e.kind.name)
                .put("key", e.key).put("text", e.text).put("major", e.major) }))
            .put("orders", JSONArray(s.orders.map { o -> JSONObject().put("at", o.at).put("wish", o.wish.name)
                .put("words", o.words) }))
            .put("said", s.said?.let { JSONObject().put("at", it.at).put("text", it.text) } ?: JSONObject.NULL)
            .put("closed", s.closed).put("lost", s.lost).toString()

        internal fun decode(raw: String): State {
            val o = requireNotNull(StrictJson.objectOrNull(raw))
            return State(rows(o, "events").mapNotNull { e ->
                Kind.entries.firstOrNull { it.name == e.optString("kind") }?.let {
                    Event(e.getLong("at"), it, e.getString("key"), e.getString("text"), e.optBoolean("major")) }
            }, rows(o, "orders").map { Order(it.getLong("at"), Wish.valueOf(it.getString("wish")), it.getString(
                "words")) },
                o.optJSONObject("said")?.let { Said(it.getLong("at"), it.getString("text")) }, o.optBoolean("closed"),
                o.optBoolean("lost"))
        }

        private fun rows(o: JSONObject, key: String) = (o.optJSONArray(key) ?: JSONArray()).let { all ->
            (0 until all.length()).map { all.getJSONObject(it) }
        }
    }
}
