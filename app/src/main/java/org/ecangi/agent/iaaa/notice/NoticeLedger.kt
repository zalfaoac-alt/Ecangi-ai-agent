package org.ecangi.agent.iaaa.notice

import android.content.Context
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What became of one notice. POSTED means Android accepted it: never that he saw it. */
internal enum class NoticeState { POSTED, BLOCKED, OFF, OPENED, DISMISSED, WITHDRAWN }

/**
 * What was said to him and what became of it (NTF-13), sealed with the phone's key. The words stay only while the
 * notice is waiting for him, so that a restart does not lose it; then only the kind, the time and the outcome stay.
 */
internal class NoticeLedger(private val file: File) {
    data class Row(
        val key: String, val kind: NoticeKind, val id: Int, val mark: String, val state: NoticeState, val at: Long,
        val reason: String = "", val title: String = "", val body: String = "",
        val place: NoticePlace = NoticePlace.CHAT, val about: String = "",
        /** The occasion it was said for, such as the hour of a reminder. */
        val occasion: String = "",
        /** One posting and no other: a late tap or sweep of an older notice never closes the newer one. */
        val token: String = ""
    )

    companion object {
        private const val MOST = 120
        private val LOCK = Any()
        /** Changes that could not be written yet, by file: kept in order and written with the next one that can be. */
        private data class Pending(val key: String, val replacing: Boolean, val apply: (List<Row>) -> List<Row>)
        private val OWED = mutableMapOf<String, MutableList<Pending>>()
        // If dissimilar operations exceed the memory bound, do not ever certify this run's history as complete.
        private val LOST = mutableSetOf<String>()

        fun of(context: Context): NoticeLedger {
            DeviceKey.init(context)
            return NoticeLedger(File(context.filesDir, "notices.json"))
        }

        fun encode(row: Row): JSONObject = JSONObject().put("key", row.key).put("kind", row.kind.name).put("id", row.id)
            .put("mark", row.mark).put("state", row.state.name).put("at", row.at).put("reason", row.reason)
            .put("title", row.title).put("body", row.body).put("place", row.place.name).put("about", row.about)
            .put("occasion", row.occasion).put("token", row.token)

        /** A row of a kind this version does not know is left out; it never breaks the rest. */
        fun decode(o: JSONObject): Row? {
            val kind = NoticeKind.entries.firstOrNull { it.name == o.optString("kind") }
            val state = NoticeState.entries.firstOrNull { it.name == o.optString("state") }
            if (kind == null || state == null) return null
            val place = NoticePlace.entries.firstOrNull { it.name == o.optString("place") } ?: NoticePlace.CHAT
            return Row(o.optString("key"), kind, o.optInt("id"), o.optString("mark"), state, o.optLong("at"),
                o.optString("reason"), o.optString("title"), o.optString("body"), place, o.optString("about"),
                o.optString("occasion"), o.optString("token"))
        }
    }

    fun all(): List<Row> = synchronized(LOCK) { withOwed(read()) }

    /** The latest known of one notice; what could not be written yet counts, also when the file cannot be opened. */
    fun row(key: String): Row? = synchronized(LOCK) {
        withOwed(runCatching { read() }.getOrDefault(emptyList())).firstOrNull { it.key == key }
    }

    /** One row for each notice, the latest last. False = it is not on the phone's storage yet. */
    fun put(row: Row): Boolean = change(row.key, replacing = true) { rows -> (rows.filterNot { it.key == row.key } + row).takeLast(MOST) }

    /**
     * He opened it or swept it away, or it no longer holds. Its words are let go. With a [token] only that very posting
     * is closed. False = the change is not on the phone's storage yet.
     */
    fun close(
        key: String, state: NoticeState, token: String? = null, reason: String = "",
        now: Long = System.currentTimeMillis()
    ): Boolean = change(key, replacing = false) { rows ->
        rows.map {
            val same = it.key == key && (token == null || it.token == token)
            if (same && it.state == NoticeState.POSTED)
                it.copy(state = state, at = now, reason = reason, title = "", body = "")
            else it
        }
    }

    /** Writes what is still owed; true when nothing is. */
    fun settle(): Boolean = synchronized(LOCK) {
        val owed = OWED[file.path] ?: return@synchronized file.path !in LOST
        val done = runCatching {
            val rows = withOwed(read())
            write(rows)
            check(read() == rows) { "The record could not be read back" }
        }.isSuccess
        if (done) OWED.remove(file.path)
        else while (owed.size > MOST) { owed.removeAt(0); LOST += file.path }
        done && file.path !in LOST
    }

    private fun change(key: String, replacing: Boolean, step: (List<Row>) -> List<Row>): Boolean = synchronized(LOCK) {
        val now = runCatching { all() }.getOrNull()
        if (now != null && step(now) == now) return@synchronized settle()
        val queue = OWED.getOrPut(file.path) { mutableListOf() }
        // Adjacent replacements of the identical key have the same final effect, including row eviction.
        // Keep earlier unrelated dismissals; never coalesce a conditional close across a distinct operation.
        if (replacing && queue.lastOrNull()?.let { it.replacing && it.key == key } == true)
            queue.removeAt(queue.lastIndex)
        queue += Pending(key, replacing, step)
        settle()
    }

    private fun withOwed(rows: List<Row>): List<Row> =
        OWED[file.path].orEmpty().fold(rows) { known, step -> step.apply(known) }

    private fun read(): List<Row> {
        val array = JSONArray(SecureJson.text(file) ?: return emptyList())
        return (0 until array.length()).mapNotNull { decode(array.getJSONObject(it)) }
    }

    private fun write(rows: List<Row>) =
        SecureJson.write(file, JSONArray().apply { rows.forEach { put(encode(it)) } }.toString())
}
