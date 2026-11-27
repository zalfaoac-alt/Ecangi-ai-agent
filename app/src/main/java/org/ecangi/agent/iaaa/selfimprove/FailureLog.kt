package org.ecangi.agent.iaaa.selfimprove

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
    enum class Kind { TOOL_FAILURE, PROVIDER_ERROR, LOW_VERIFICATION, REVISION_DISCARDED }

    data class Event(val time: Long, val kind: Kind, val key: String, val example: String)

    companion object {
        const val MAX_EVENTS = 500
        const val MAX_EXAMPLE = 160
    }

    @Synchronized
    fun all(): List<Event> {
        if (!file.exists()) return emptyList()
        return try {
            val rows = JSONObject(org.ecangi.agent.iaaa.deepmemory.SecureJson.text(file) ?: return emptyList()).getJSONArray("events")
            (0 until rows.length()).map { i ->
                val o = rows.getJSONObject(i)
                Event(o.getLong("time"), Kind.valueOf(o.getString("kind")), o.getString("key"), o.optString("example"))
            }
        } catch (_: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
            emptyList()   // key unavailable right now: kept as it is
        } catch (_: Exception) {
            StorageRecovery.moveAside(file, "improvement log")
            emptyList()
        }
    }

    @Synchronized
    fun record(kind: Kind, key: String, example: String, now: Long = System.currentTimeMillis()) {
        val events = (all() + Event(now, kind, key.take(80), example.replace(Regex("\\s+"), " ").trim().take(MAX_EXAMPLE)))
            .takeLast(MAX_EVENTS)
        val rows = JSONArray()
        events.forEach { rows.put(JSONObject().put("time", it.time).put("kind", it.kind.name).put("key", it.key).put("example", it.example)) }
        file.parentFile?.mkdirs()
        // Holds his questions: sealed like memory; without the key the event is simply not logged.
        runCatching { org.ecangi.agent.iaaa.deepmemory.SecureJson.write(file, JSONObject().put("v", 1).put("events", rows).toString()) }
    }
}
