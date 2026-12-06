package org.ecangi.agent.iaaa

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

/**
 * Memory entries in a JSON file, sealed with the phone's key (SecureJson). Writes are atomic; an unreadable file is set aside
 * (StorageRecovery) instead of being treated as empty and overwritten.
 */
class MemoryStore(private val file: File) {

    fun load(): List<SovereignMemory.Entry> {
        if (!org.ecangi.agent.iaaa.deepmemory.SecureJson.exists(file)) return emptyList()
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
            if (org.ecangi.agent.iaaa.deepmemory.SecureJson.setAsideStored(file))
                throw org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged("explicit memory was unreadable and set aside", e)
            StorageRecovery.moveAside(file, "The memory file")
            emptyList()
        }
    }

    /** Trash is authority, not a cache. An old snapshot could omit a later trash decision. */
    internal fun loadTrash(): List<SovereignMemory.Entry> = loadAuthoritative("trash")

    /** A portable backup cannot replace a last-known-good copy with recovered or guessed explicit notes. */
    internal fun loadActiveForBackup(): List<SovereignMemory.Entry> = loadAuthoritative("active notes")

    private fun loadAuthoritative(label: String): List<SovereignMemory.Entry> {
        return try {
            // Unified vault: the stored record is the authority; a set-aside record is never read as "empty".
            org.ecangi.agent.iaaa.deepmemory.SecureJson.storedBytes(file)?.let { return rows(org.ecangi.agent.iaaa.deepmemory.SecureJson.decode(it)) }
            // Set aside and not yet decided by the owner: storedBytes already refused. Decided: an empty authority.
            check((org.ecangi.agent.iaaa.deepmemory.SecureJson.lastAsideAt(file) ?: 0) <= org.ecangi.agent.iaaa.deepmemory.SecureJson.acknowledgedAt) {
                "explicit-memory record was set aside and needs review" }
            if (!org.ecangi.agent.iaaa.deepmemory.SecureJson.legacyReadable(file)) return emptyList()
            fun absent(candidate: File) = java.nio.file.Files.notExists(candidate.toPath())
            if (absent(file)) {
                // A missing primary alongside interrupted writes is not an empty destination.
                check(listOf(".prev", ".tmp", ".prev.tmp").all { absent(File(file.path + it)) }) {
                    "explicit-memory primary is missing and recovery files exist"
                }
                val parent = file.absoluteFile.parentFile!!
                val siblings = if (java.nio.file.Files.notExists(parent.toPath())) emptyArray()
                    else checkNotNull(parent.list()) { "explicit-memory directory unavailable" }
                if (siblings.none { it.startsWith("${file.name}.damaged-") || it.startsWith("${file.name}.lost-key-") })
                    return emptyList()
            }
            rows(org.ecangi.agent.iaaa.deepmemory.SecureJson.decode(file.readBytes()))
        } catch (e: Exception) {
            throw org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged("The current explicit-memory $label could not be read.", e)
        }
    }

    private fun rows(text: String): List<SovereignMemory.Entry> {
        check(!text.contains('\u0000')) { "unexpected NUL in explicit memory" }
        val reader = JSONTokener(text)
        val array = reader.nextValue() as? JSONArray ?: error("explicit-memory file is not an array")
        check(reader.nextClean() == '\u0000' && !reader.more()) { "extra data after explicit-memory records" }
        val rows = decode(array).distinct()
        check(rows.map { it.id }.toSet().size == rows.size) { "conflicting explicit-memory records" }
        return rows
    }

    private fun decode(text: String): List<SovereignMemory.Entry> = decode(JSONArray(text))

    private fun decode(arr: JSONArray): List<SovereignMemory.Entry> {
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
