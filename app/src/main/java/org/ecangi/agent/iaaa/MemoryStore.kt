package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Explicit memory and its trash only. Other JSON stores retain their own recovery behavior. */
class MemoryStore(private val file: File) {
    companion object { private val LOCK = Any() }
    private val previous get() = File(file.path + ".prev")

    private fun parse(text: String): List<SovereignMemory.Entry> = JSONArray(text).let { arr ->
        List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            SovereignMemory.Entry(obj.getString("id"), obj.getString("key"), obj.getString("value"),
                obj.optLong("timestamp", 0L))
        }
    }

    private fun decode(source: File): Result<String> = runCatching {
        SecureJson.decode(source.readBytes()).also { parse(it) }
    }

    fun load(): List<SovereignMemory.Entry> = synchronized(LOCK) {
        if (!file.exists() && !previous.exists()) return@synchronized emptyList()
        val current = decode(file)
        val valid = current.getOrNull() ?: decode(previous).getOrNull()
            ?: throw SecureJson.Damaged("Explicit memory is unreadable; recovery is required.", current.exceptionOrNull())
        parse(valid)
    }

    fun save(entries: List<SovereignMemory.Entry>) = synchronized(LOCK) {
        val arr = JSONArray(entries.map { entry -> JSONObject().put("id", entry.id).put("key", entry.key)
            .put("value", entry.value).put("timestamp", entry.timestamp) })
        if (DeviceKey.lost) throw SecureJson.Damaged("The phone's memory key is unavailable; no write was made.")
        val encoded = SecureJson.encode(arr.toString())
        if (file.exists() || previous.exists()) {
            val current = decode(file).getOrNull()
            if (current != null) {
                // Do not replace primary unless its validated, sealed predecessor was successfully saved.
                StorageRecovery.writeAtomically(previous, SecureJson.encode(current))
            } else {
                if (decode(previous).isFailure)
                    throw SecureJson.Damaged("No valid explicit memory copy; nothing was overwritten.")
                if (file.exists() && StorageRecovery.moveAside(file, "The memory file") == null)
                    throw SecureJson.Damaged("Could not preserve damaged memory; nothing was overwritten.")
            }
        }
        StorageRecovery.writeAtomically(file, encoded)
    }
}
