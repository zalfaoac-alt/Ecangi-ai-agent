package org.ecangi.agent.iaaa.actions

import android.content.Context
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject

/**
 * The record of actions, sealed on this phone. It is bounded; looks at data leave first, what changed something last.
 */
internal class ActionLog(private val file: File, private val writer: Executor = Executor { it.run() }) {
    private val lock = StorageRecovery.lockOf(file)

    fun add(entry: ActionEntry) = writer.execute {
        runCatching { synchronized(lock) { write(bounded(read() + entry)) } }
            .onFailure { StorageRecovery.report(tr("تعذّرت إضافة عمل إلى سجل الأعمال.")) }
    }

    /** Written at once and read back by the next look: he sees the line change when he takes the action back. */
    fun undone(entry: ActionEntry, at: Long) = synchronized(lock) {
        write(read().map { if (it.same(entry)) it.copy(undone = at) else it })
    }

    /** Newest first. Throws when the record is there and cannot be opened: that is not "nothing was done". */
    fun all(): List<ActionEntry> = synchronized(lock) { read() }.asReversed()

    private fun write(entries: List<ActionEntry>) =
        SecureJson.write(file, JSONObject().put("actions", JSONArray(entries.map(::encode))).toString())

    private fun read(): List<ActionEntry> {
        var out = emptyList<ActionEntry>()
        SecureJson.read(file) { text ->
            val rows = JSONObject(text).getJSONArray("actions")
            out = List(rows.length()) { decode(rows.getJSONObject(it)) }
        }
        return out
    }

    private fun encode(e: ActionEntry) = JSONObject().put("at", e.at).put("tool", e.tool).put("target", e.target)
        .put("account", e.account).put("reads", e.reads).put("source", e.source.name).put("end", e.end.name)
        .put("code", e.code).put("ms", e.millis).put("undo", JSONArray(e.undo)).put("undone", e.undone)
        .put("chat", e.chat).put("after", JSONArray(e.after))

    private fun decode(o: JSONObject) = ActionEntry(o.getLong("at"), o.getString("tool"), o.optString("target"),
        o.optString("account"), o.optBoolean("reads"), ActionEntry.Source.valueOf(o.getString("source")),
        ActionEntry.End.valueOf(o.getString("end")), o.optString("code"), o.optLong("ms"),
        o.optJSONArray("undo")?.let { ids -> List(ids.length()) { ids.getString(it) } }.orEmpty(), o.optLong("undone"),
        o.optString("chat"), o.optJSONArray("after")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty())

    companion object {
        const val NAME = "actions.json"
        const val MOST = 500
        const val MOST_READS = 150
        private const val IDLE_SECONDS = 5L

        @Volatile var current: ActionLog? = null

        /** One writer thread that ends when idle: the order is kept and no answer waits for the disk. */
        fun install(context: Context) {
            val one = ThreadPoolExecutor(1, 1, IDLE_SECONDS, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
                allowCoreThreadTimeOut(true)
            }
            current = ActionLog(File(File(context.applicationContext.noBackupFilesDir, "actions"), NAME), one)
        }

        /** Pure: oldest first in and out. */
        fun bounded(entries: List<ActionEntry>): List<ActionEntry> {
            val tooManyReads = (entries.count { it.reads } - MOST_READS).coerceAtLeast(0)
            var dropped = 0
            return entries.filterNot { it.reads && dropped < tooManyReads && ++dropped > 0 }.takeLast(MOST)
        }
    }
}
