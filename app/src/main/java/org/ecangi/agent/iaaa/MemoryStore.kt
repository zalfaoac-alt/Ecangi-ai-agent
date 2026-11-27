package org.ecangi.agent.iaaa

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Memory entries in a JSON file, sealed with the phone's key (SecureJson). Writes are atomic; an unreadable file is set aside
 * (StorageRecovery) instead of being treated as empty and overwritten.
 */
class MemoryStore(private val file: File) {

    fun load(): List<SovereignMemory.Entry> {
        if (!file.exists()) return emptyList()
        return try {
            // Sealed like the rest of memory (an older plain file is read once and sealed on the next save).
            val text = org.ecangi.agent.iaaa.deepmemory.SecureJson.text(file) ?: return emptyList()
            if (text.isBlank()) return emptyList()
            val arr = JSONArray(text)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        SovereignMemory.Entry(
                            id = obj.getString("id"),
                            key = obj.getString("key"),
                            value = obj.getString("value"),
                            timestamp = obj.optLong("timestamp", 0L)
                        )
                    )
                }
            }
        } catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
            // The key is unavailable right now: NOT "no memories" (a later save would replace them). The caller fails,
            // nothing is marked loaded, and the file is kept exactly as it is.
            throw e
        } catch (e: Exception) {
            StorageRecovery.moveAside(file, "The memory file")
            emptyList()
        }
    }

    fun save(entries: List<SovereignMemory.Entry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("key", e.key)
                put("value", e.value)
                put("timestamp", e.timestamp)
            })
        }
        org.ecangi.agent.iaaa.deepmemory.SecureJson.write(file, arr.toString())   // fails closed without the key
    }
}
