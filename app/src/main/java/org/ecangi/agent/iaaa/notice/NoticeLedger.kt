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
        val place: NoticePlace = NoticePlace.CHAT, val about: String = ""
    )

    companion object {
        private const val MOST = 120
        private val LOCK = Any()

        fun of(context: Context): NoticeLedger {
            DeviceKey.init(context)
            return NoticeLedger(File(context.filesDir, "notices.json"))
        }

        fun encode(row: Row): JSONObject = JSONObject().put("key", row.key).put("kind", row.kind.name).put("id", row.id)
            .put("mark", row.mark).put("state", row.state.name).put("at", row.at).put("reason", row.reason)
            .put("title", row.title).put("body", row.body).put("place", row.place.name).put("about", row.about)

        /** A row of a kind this version does not know is left out; it never breaks the rest. */
        fun decode(o: JSONObject): Row? {
            val kind = NoticeKind.entries.firstOrNull { it.name == o.optString("kind") }
            val state = NoticeState.entries.firstOrNull { it.name == o.optString("state") }
            if (kind == null || state == null) return null
            val place = NoticePlace.entries.firstOrNull { it.name == o.optString("place") } ?: NoticePlace.CHAT
            return Row(o.optString("key"), kind, o.optInt("id"), o.optString("mark"), state, o.optLong("at"),
                o.optString("reason"), o.optString("title"), o.optString("body"), place, o.optString("about"))
        }
    }

    fun all(): List<Row> = synchronized(LOCK) { read() }
    fun row(key: String): Row? = all().firstOrNull { it.key == key }

    /** One row for each notice, the latest last. */
    fun put(row: Row) = synchronized(LOCK) {
        write((read().filterNot { it.key == row.key } + row).takeLast(MOST))
    }

    /** He opened it or swept it away, or it no longer holds. Its words are let go. */
    fun close(key: String, state: NoticeState, now: Long = System.currentTimeMillis()) = synchronized(LOCK) {
        val rows = read()
        val closed = rows.map {
            if (it.key == key && it.state == NoticeState.POSTED) it.copy(state = state, at = now, title = "", body = "")
            else it
        }
        if (closed != rows) write(closed)
    }

    private fun read(): List<Row> {
        val array = JSONArray(SecureJson.text(file) ?: return emptyList())
        return (0 until array.length()).mapNotNull { decode(array.getJSONObject(it)) }
    }

    private fun write(rows: List<Row>) =
        SecureJson.write(file, JSONArray().apply { rows.forEach { put(encode(it)) } }.toString())
}
