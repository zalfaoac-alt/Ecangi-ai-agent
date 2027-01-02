package org.ecangi.agent.iaaa.waiting

import android.content.Context
import java.io.File
import java.util.UUID
import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject

/**
 * What work done in his absence prepared and may not do without him: the exact call, kept sealed on this phone until he
 * says yes or no. Nothing here runs by itself, and it is taken out before it runs, so it can never run twice.
 */
internal class WaitingActions(private val file: File) {
    /** [said] = the order it came from; [after] = what had been read from outside before it was asked for. */
    data class Item(val id: String, val tool: String, val arguments: String, val said: String, val at: Long,
                    val after: List<String> = emptyList())

    private val lock = StorageRecovery.lockOf(file)

    /** Throws when the list cannot be read: that is not "nothing waits". */
    fun all(): List<Item> = synchronized(lock) { read() }

    /**
     * The same call asked for again waits once, under its latest order. Returns it, or null when it could not be kept.
     */
    fun add(tool: String, arguments: JSONObject, said: String, after: List<String>, now: Long =
        System.currentTimeMillis()): Item? = synchronized(lock) {
        val rows = read()
        val text = arguments.toString()
        val item = Item(UUID.randomUUID().toString(), tool, text, said, now, after)
        item.takeIf { write(rows.filterNot { it.tool == tool && it.arguments == text } + it) }
    }

    /** Removes it and hands it over; null = it is not there any more (already done, or dropped). */
    fun take(id: String): Item? = synchronized(lock) {
        val rows = read()
        rows.firstOrNull { it.id == id }?.takeIf { write(rows - it) }
    }

    /** It did not start: it waits again as it was. */
    fun putBack(item: Item): Boolean = synchronized(lock) { read().let { rows -> rows.any { it.id == item.id } ||
        write(rows + item) } }

    private fun read(): List<Item> {
        var out = emptyList<Item>()
        SecureJson.read(file) { text ->
            val rows = JSONArray(text)
            out = List(rows.length()) { i ->
                val o = rows.getJSONObject(i)
                val after = o.optJSONArray("after") ?: JSONArray()
                Item(o.getString("id"), o.getString("tool"), o.getString("arguments"), o.optString("said"),
                    o.getLong("at"),
                    List(after.length()) { after.getString(it) })
            }
        }
        return out
    }

    private fun write(rows: List<Item>): Boolean = runCatching {
        SecureJson.write(file, JSONArray(rows.map { JSONObject().put("id", it.id).put("tool", it.tool).put("arguments",
            it.arguments)
            .put("said", it.said).put("at", it.at).put("after", JSONArray(it.after)) }).toString())
    }.isSuccess

    companion object {
        const val FILE_NAME = "waiting_actions.json"
        /** What the mind is told: nothing was done, and the owner will find it. */
        const val CODE = "WAITS_FOR_OWNER"

        fun of(context: Context): WaitingActions {
            DeviceKey.init(context)
            return WaitingActions(File(context.applicationContext.filesDir, FILE_NAME))
        }
    }
}
