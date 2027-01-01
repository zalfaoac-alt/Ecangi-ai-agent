package org.ecangi.agent.iaaa.notice

import android.content.Context
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What became of one notice. POSTED means a presentation was requested; only the matching observation proves it appeared, never that he saw it. */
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
        private const val GAP_FIELD = "record_gap_since"
        private const val GAP_LATEST = "record_gap_latest"
        private data class Record(val rows: List<Row>, val gapSince: Long = 0, val gapLatest: Long = gapSince)
        private data class Applied(val rows: List<Row>, val gap: Boolean = false)
        private data class Pending(val key: String, val replacing: Boolean, val apply: (List<Row>) -> Applied)
        private val OWED = mutableMapOf<String, MutableList<Pending>>()
        // If dissimilar operations exceed the memory bound, do not ever certify this run's history as complete.
        private val LOST = mutableMapOf<String, Long>()

        fun of(context: Context): NoticeLedger {
            DeviceKey.init(context)
            return NoticeLedger(File(context.filesDir, "notices.json"))
        }

        fun encode(row: Row): JSONObject = encodeClean(row.withoutFinishedWords())

        private fun encodeClean(row: Row): JSONObject = JSONObject().put("key", row.key).put("kind", row.kind.name).put("id", row.id)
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
                o.optString("occasion"), o.optString("token")).withoutFinishedWords()
        }
    }

    fun all(): List<Row> = synchronized(LOCK) { withOwed(read().rows).rows }

    /** The latest known of one notice; what could not be written yet counts, also when the file cannot be opened. */
    fun row(key: String): Row? = synchronized(LOCK) {
        withOwed(runCatching { read().rows }.getOrDefault(emptyList())).rows.firstOrNull { it.key == key }
    }

    /** One row for each notice, the latest last. False = it is not on the phone's storage yet. */
    fun put(row: Row): Boolean = change(row.key, replacing = true) { rows ->
        val next = (rows.filterNot { it.key == row.key } + row.withoutFinishedWords()).toMutableList()
        var gap = false
        while (next.size > MOST) {
            val discard = next.indexOfFirst { !waiting(it) }.takeIf { it >= 0 } ?: 0
            val removed = next.removeAt(discard)
            if (waiting(removed) || removed.key == row.key) gap = true
        }
        Applied(next, gap)
    }

    /**
     * He opened it or swept it away, or it no longer holds. Its words are let go. With a [token] only that very posting
     * is closed. False = the change is not on the phone's storage yet.
     */
    fun close(
        key: String, state: NoticeState, token: String? = null, reason: String = "",
        now: Long = System.currentTimeMillis()
    ): Boolean = change(key, replacing = false) { rows ->
        Applied(rows.map {
            val same = it.key == key && (token == null || it.token == token)
            if (same && it.state == NoticeState.POSTED)
                it.copy(state = state, at = now, reason = reason, title = "", body = "")
            else it
        })
    }

    /** A late observation cannot certify a replacement or reopen a closed notification. */
    fun observe(key: String, token: String): Boolean = change(key, replacing = false) { rows ->
        Applied(rows.map {
            val sameGeneration = token.isNotBlank() && it.key == key && it.token == token
            if (sameGeneration && it.state == NoticeState.POSTED)
                it.copy(reason = Notices.PRESENTED)
            else it
        })
    }

    /** Writes what is still owed; true when nothing is. */
    fun settle(): Boolean = synchronized(LOCK) {
        val owed = OWED[file.path]
        val now = System.currentTimeMillis()
        if (owed == null) return@synchronized runCatching {
            file.path !in LOST && !activeGap(read().gapLatest, now)
        }.getOrDefault(false)
        val durable = runCatching {
            val before = read()
            val applied = withOwed(before.rows)
            val freshLoss = LOST[file.path] ?: if (applied.gap) now else 0L
            val recent = activeGap(before.gapLatest, now)
            val gap = if (recent) before.gapSince else freshLoss
            val latest = if (recent) maxOf(before.gapLatest, freshLoss) else freshLoss
            val record = Record(applied.rows, gap, latest)
            write(record)
            check(read() == record) { "The record could not be read back" }
            record
        }.getOrNull()
        if (durable != null) {
            OWED.remove(file.path)
            LOST.remove(file.path)
        } else while (owed.size > MOST) {
            owed.removeAt(0)
            LOST.putIfAbsent(file.path, now)
        }
        durable != null && !activeGap(durable.gapLatest, now)
    }

    private fun change(key: String, replacing: Boolean, step: (List<Row>) -> Applied): Boolean = synchronized(LOCK) {
        val now = runCatching { all() }.getOrNull()
        if (now != null) {
            val checked = step(now)
            if (checked.rows == now && !checked.gap) return@synchronized settle()
        }
        val queue = OWED.getOrPut(file.path) { mutableListOf() }
        // Adjacent replacements of the identical key have the same final effect, including row eviction.
        // Keep earlier unrelated dismissals; never coalesce a conditional close across a distinct operation.
        if (replacing && queue.lastOrNull()?.let { it.replacing && it.key == key } == true)
            queue.removeAt(queue.lastIndex)
        queue += Pending(key, replacing, step)
        settle()
    }

    private fun withOwed(rows: List<Row>): Applied =
        OWED[file.path].orEmpty().fold(Applied(rows)) { known, step ->
            val applied = step.apply(known.rows)
            Applied(applied.rows, known.gap || applied.gap)
        }

    /** Retain the array format; legacy readers ignore this metadata-only row. */
    private fun read(): Record {
        val array = JSONArray(SecureJson.text(file) ?: return Record(emptyList()))
        val entries = (0 until array.length()).map { array.getJSONObject(it) }
        val metadata = entries.filter { it.has(GAP_FIELD) }
        require(metadata.size <= 1) { "Invalid notification history gap" }
        val info = metadata.singleOrNull()
        fun time(key: String): Long {
            val value = info?.opt(key)
            require(value is Int || value is Long) { "Invalid notification history gap" }
            return (value as Number).toLong().also { require(it > 0) }
        }
        val gap = if (info == null) 0L else time(GAP_FIELD)
        val latest = if (info?.has(GAP_LATEST) == true) time(GAP_LATEST).also { require(it >= gap) } else gap
        val rows = entries.mapNotNull(::decode)
        require(rows.map { it.key }.distinct().size == rows.size) { "Duplicate notification identity" }
        return Record(rows, gap, latest)
    }

    private fun write(record: Record) =
        SecureJson.write(file, JSONArray().apply {
            if (record.gapSince > 0) put(JSONObject().put(GAP_FIELD, record.gapSince).put(GAP_LATEST, record.gapLatest))
            record.rows.forEach { put(encode(it)) }
        }.toString())
}

/** Legacy sealed records may predate the invariant; do not expose their terminal words. */
private fun NoticeLedger.Row.withoutFinishedWords(): NoticeLedger.Row =
    if (state == NoticeState.POSTED) this else copy(title = "", body = "")

private fun waiting(row: NoticeLedger.Row) = row.state == NoticeState.POSTED &&
    row.kind.level != NoticeLevel.PROGRESS && row.body.isNotEmpty()

private const val GAP_LIFE = 7 * 24 * 3_600_000L
private fun activeGap(since: Long, now: Long) =
    since > 0 && (now < since || now - since < GAP_LIFE)
