package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.SovereignMemory
import org.json.JSONArray
import org.json.JSONObject

/** Portable explicit notes. No task state, device keys, or paths. */
internal object ExplicitMemoryBackup {
    const val FIELD = "explicit_notes"
    private val generatedId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
    private val legacyId = Regex("[A-Za-z0-9._-]{1,80}")

    /** IDs are opaque; UUID digits can resemble an account number to the free-text masker. */
    private fun safeId(id: String): Boolean = generatedId.matches(id) ||
        legacyId.matches(id) && BackupSecretValues.text(id) == id

    private fun sanitize(entry: SovereignMemory.Entry): SovereignMemory.Entry {
        val key = BackupSecretValues.text(entry.key)
        val value = BackupSecretValues.text(entry.value)
        // A credential label and its value can be separated into distinct fields.
        val joined = BackupSecretValues.text("${entry.key}: ${entry.value}")
        return entry.copy(key = key, value = if (joined != "$key: $value") "•••" else value)
    }

    fun encode(snapshot: SovereignMemory.Snapshot): JSONObject =
        JSONObject().put("active", encodeRows(snapshot.active)).put("trash", encodeRows(snapshot.trash))
            // C4-AUD-03: the ids (never content) of notes he permanently deleted, so the decision survives a new phone.
            .put("deleted", JSONArray().apply { snapshot.deleted.filter(::safeId).sorted().forEach { put(it) } })

    private fun encodeRows(items: List<SovereignMemory.Entry>): JSONArray = JSONArray().apply {
        items.map(::sanitize).forEach { e ->
            require(safeId(e.id)) { "unsafe explicit note identifier" }
            put(JSONObject().put("id", e.id).put("key", e.key).put("value", e.value).put("timestamp", e.timestamp))
        }
    }

    fun decode(json: JSONObject): SovereignMemory.Snapshot {
        val seen = HashSet<String>()
        fun rows(key: String): List<SovereignMemory.Entry> {
            val arr = json.getJSONArray(key)
            return (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val id = o.get("id") as? String ?: error("invalid explicit note identifier")
                require(id.isNotBlank() && id.length <= 80 && seen.add(id)) { "invalid or conflicting explicit note identifier" }
                require(safeId(id)) { "unsafe explicit note identifier" }
                val label = o.get("key") as? String ?: error("invalid explicit note label")
                val value = o.get("value") as? String ?: error("invalid explicit note value")
                val timestamp = when (val t = o.get("timestamp")) {
                    is Int -> t.toLong()
                    is Long -> t
                    else -> error("invalid explicit note timestamp")
                }
                sanitize(SovereignMemory.Entry(id, label, value, timestamp))
            }
        }
        val active = rows("active"); val trash = rows("trash")
        // Optional (backups before C4 have none). An id cannot be both deleted and present.
        val deleted = json.optJSONArray("deleted")?.let { arr -> (0 until arr.length()).mapTo(HashSet()) { i ->
            val id = arr.get(i) as? String ?: error("invalid explicit note identifier")
            require(id.isNotBlank() && id.length <= 80 && safeId(id) && seen.add(id)) { "invalid or conflicting explicit note identifier" }
            id } } ?: emptySet()
        return SovereignMemory.Snapshot(active, trash, deleted)
    }
}
