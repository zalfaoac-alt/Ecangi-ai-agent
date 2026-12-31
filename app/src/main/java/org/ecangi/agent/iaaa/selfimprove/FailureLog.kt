package org.ecangi.agent.iaaa.selfimprove

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.StorageRecovery
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * SI v1: what went wrong, kept only on the phone. Each event has a kind, a short key that groups
 * repeats (a tool name, a host, an HTTP code) and a short example. No answer text, no page text.
 * The newest MAX_EVENTS are kept; a damaged file is moved aside and a new log starts.
 */
class FailureLog(private val file: File) {
    /** The chat, the backup and the screens hold their own log over the one file. */
    private val lock = StorageRecovery.lockOf(file)

    enum class Kind { TOOL_FAILURE, PROVIDER_ERROR, LOW_VERIFICATION, REVISION_DISCARDED }

    data class Event(val time: Long, val kind: Kind, val key: String, val example: String)

    companion object {
        const val MAX_EVENTS = 500
        const val MAX_EXAMPLE = 160
    }

    /** For the screens: what cannot be read is shown as none. */
    fun all(): List<Event> = synchronized(lock) {
        try { readable() } catch (_: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { emptyList() }
    }

    /** Throws when the log is there but can neither be read nor set aside, so nothing is written over it. */
    private fun readable(): List<Event> {
        if (!org.ecangi.agent.iaaa.deepmemory.SecureJson.exists(file)) return emptyList()
        return try {
            val rows = JSONObject(org.ecangi.agent.iaaa.deepmemory.SecureJson.text(file) ?: return emptyList()).getJSONArray("events")
            (0 until rows.length()).map { i ->
                val o = rows.getJSONObject(i)
                Event(o.getLong("time"), Kind.valueOf(o.getString("kind")), o.getString("key"), o.optString("example"))
            }
        } catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
            throw e   // key unavailable right now: kept as it is
        } catch (_: Exception) {
            if (!org.ecangi.agent.iaaa.deepmemory.SecureJson.setAsideStored(file))
                StorageRecovery.keepOrRefuse(file, tr("سجل التحسين"))
            emptyList()
        }
    }

    /** EAG-014: every event for the backup. Unlike [all], a key problem throws instead of reading as an empty log. */
    fun strict(): List<Event> = synchronized(lock) { org.ecangi.agent.iaaa.deepmemory.SecureJson.text(file) }?.let { text ->
        val rows = JSONObject(text).getJSONArray("events")
        (0 until rows.length()).map { i -> val o = rows.getJSONObject(i)
            Event(o.getLong("time"), Kind.valueOf(o.getString("kind")), o.getString("key"), o.optString("example")) }
    } ?: emptyList()

    /** EAG-014 restore: union with the events here, newest MAX_EVENTS kept. Key or write trouble throws (never a silent loss). */
    fun mergeFrom(incoming: List<Event>): Int = synchronized(lock) {
        val current = strict()
        val clean = incoming.map { it.copy(key = it.key.take(80), example = it.example.replace(Regex("\\s+"), " ").trim().take(MAX_EXAMPLE)) }
        val merged = (current + clean).distinct().sortedBy { it.time }.takeLast(MAX_EVENTS)
        val added = merged.count { it !in current }
        if (added == 0) return@synchronized 0
        val rows = JSONArray()
        merged.forEach { rows.put(JSONObject().put("time", it.time).put("kind", it.kind.name).put("key", it.key).put("example", it.example)) }
        file.parentFile?.mkdirs()
        org.ecangi.agent.iaaa.deepmemory.SecureJson.write(file, JSONObject().put("v", 1).put("events", rows).toString())
        added
    }

    /** false = the event could not be kept (log unreadable, key unavailable, phone full); the log is as it was. */
    fun record(kind: Kind, key: String, example: String, now: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        // A log that can neither be read nor set aside stays as it is; the event is then not logged.
        val before = runCatching { readable() }.getOrNull() ?: return@synchronized false
        val short = example.replace(Regex("\\s+"), " ").trim().take(MAX_EXAMPLE)
        val events = (before + Event(now, kind, key.take(80), short))
            .takeLast(MAX_EVENTS)
        val rows = JSONArray()
        events.forEach { rows.put(JSONObject().put("time", it.time).put("kind", it.kind.name).put("key", it.key).put("example", it.example)) }
        file.parentFile?.mkdirs()
        // Holds his questions: sealed like memory; without the key the event is simply not logged.
        runCatching { org.ecangi.agent.iaaa.deepmemory.SecureJson.write(file, JSONObject().put("v", 1).put("events", rows).toString()) }.isSuccess
    }
}
