package org.ecangi.agent.iaaa.watch

import android.content.Context
import java.io.File
import java.util.UUID
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson

/** What Eagle watches for him, sealed on the phone. Stopping one keeps it with its history; only he removes it. */
internal class WatchStore(private val file: File) {
    fun all(): List<Watch> = synchronized(LOCK) { read() }
    fun get(id: String): Watch? = all().firstOrNull { it.id == id }

    fun add(subject: String, tellWhen: String, everyMinutes: Int, until: Long, now: Long): Watch = synchronized(LOCK) {
        val watch = Watch(UUID.randomUUID().toString().take(ID_LENGTH), subject, tellWhen,
            maxOf(everyMinutes, Watch.SOONEST), now, until, nextAt = now)
        write(read() + watch)
        watch
    }

    fun update(id: String, edit: (Watch) -> Watch): Watch? = synchronized(LOCK) {
        val rows = read()
        val old = rows.firstOrNull { it.id == id } ?: return null
        val new = edit(old)
        if (new != old) write(rows.map { if (it.id == id) new else it })
        new
    }

    /** Whether it was switched, changed or removed since [begun]: then a look that began before counts for nothing. */
    fun still(begun: Watch): Boolean = runCatching { get(begun.id)?.let { it.on && it.turn == begun.turn } == true }
        .getOrDefault(false)

    fun turn(id: String, on: Boolean, now: Long): Watch? =
        update(id) { it.copy(on = on, turn = it.turn + 1, nextAt = if (on) now else it.nextAt, until =
            if (on && it.finished(now)) 0 else it.until, misses = 0) }

    /** From a copy of his memory: what this phone does not have comes back at rest, and he sets it going himself. */
    fun mergeFrom(copy: List<Watch>): Int = synchronized(LOCK) {
        val rows = read()
        val missing = copy.filter { w -> rows.none { it.id == w.id } }.map {
            it.copy(on = false, turn = it.turn + 1, owed = "") }
        if (missing.isNotEmpty()) write(rows + missing)
        missing.size
    }

    fun remove(id: String): Boolean = synchronized(LOCK) {
        val rows = read()
        val left = rows.filterNot { it.id == id }
        // Twice: the previous version kept beside the file still named it.
        if (left.size != rows.size) repeat(2) { write(left) }
        left.size != rows.size
    }

    private fun read(): List<Watch> = SecureJson.text(file)?.let(WatchCodec::decode).orEmpty()
    private fun write(rows: List<Watch>) = SecureJson.write(file, WatchCodec.encode(rows))

    companion object {
        const val FILE_NAME = "watches.json"
        private val LOCK = Any()
        private const val ID_LENGTH = 8
        fun of(context: Context): WatchStore {
            DeviceKey.init(context)
            return WatchStore(File(context.filesDir, FILE_NAME))
        }
    }
}
