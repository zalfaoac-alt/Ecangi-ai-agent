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
            decode(text)
        } catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
            // The key is unavailable right now: NOT "no memories" (a later save would replace them). The caller fails,
            // nothing is marked loaded, and the file is kept exactly as it is.
            throw e
        } catch (e: Exception) {
            StorageRecovery.moveAside(file, "The memory file")
            emptyList()
        }
    }

    /** Trash is authority, not a cache. An old snapshot could omit a later trash decision. */
    internal fun loadTrash(): List<SovereignMemory.Entry> {
        if (!file.exists() && !File(file.path + ".prev").exists()) return emptyList()
        return try {
            decode(org.ecangi.agent.iaaa.deepmemory.SecureJson.decode(file.readBytes()))
        } catch (e: Exception) {
            throw org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged("The current explicit-memory trash could not be read; memory access is held.", e)
        }
    }

    private fun decode(text: String): List<SovereignMemory.Entry> {
        val arr = JSONArray(text)
        return (0 until arr.length()).map { i ->
            val obj = arr.getJSONObject(i)
            SovereignMemory.Entry(obj.getString("id"), obj.getString("key"), obj.getString("value"), obj.optLong("timestamp", 0L))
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
