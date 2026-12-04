package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

/** Explicit memory and its trash only. Other JSON stores retain their own recovery behavior. */
class MemoryStore(private val file: File) {
    companion object { private val LOCK = Any() }
    private val previous get() = File(file.path + ".prev")

    private fun parse(text: String): List<SovereignMemory.Entry> {
        val tokener = JSONTokener(text)
        val arr = tokener.nextValue() as? JSONArray ?: error("Explicit memory must be an entry list")
        check(tokener.nextClean() == '\u0000') { "Unexpected data after memory entries" }
        return List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            SovereignMemory.Entry(obj.getString("id"), obj.getString("key"), obj.getString("value"), obj.optLong("timestamp", 0L))
        }
    }

    private fun decode(source: File): Result<String> = runCatching {
        SecureJson.decode(source.readBytes()).also { parse(it) }
    }

    fun load(): List<SovereignMemory.Entry> = synchronized(LOCK) {
        if (!file.exists() && !previous.exists()) return@synchronized emptyList()
        val current = decode(file)
        current.getOrNull()?.let { return@synchronized parse(it) }
        val recovered = decode(previous).getOrNull()
            ?: throw SecureJson.Damaged("Explicit memory is unreadable; recovery is required.", current.exceptionOrNull())
        StorageRecovery.reportRecovered("The memory file")
        parse(recovered)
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

    /** Explicitly empty the live trash and its automatic fallback. Never erase a damaged store implicitly. */
    internal fun emptyWithPredecessor() = synchronized(LOCK) {
        if (!file.exists() && !previous.exists()) return@synchronized
        if (DeviceKey.lost || (decode(file).isFailure && decode(previous).isFailure))
            throw SecureJson.Damaged("Refusing to erase an unreadable memory store.")
        val empty = SecureJson.encode("[]")
        // Once this returns, neither primary nor automatic predecessor has entries. On failure the old primary stays.
        StorageRecovery.writeAtomically(previous, empty)
        StorageRecovery.writeAtomically(file, empty)
    }

}
