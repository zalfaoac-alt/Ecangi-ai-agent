package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.security.MessageDigest
import java.util.UUID

/** Portable generation layout. Only these named sections are included; there are no credentials or device keys. */
internal object MemoryBackupManifest {
    const val FORMAT = "eagle-memory"
    const val VERSION = 2
    private val sections = listOf("facts", "summaries", "sessions", "projects")

    fun build(id: UUID, exported: Long, facts: JSONArray, summaries: JSONObject, sessions: JSONArray,
              projects: JSONArray): JSONObject {
        val root = JSONObject().put("format", FORMAT).put("version", VERSION).put("exported", exported)
            .put("facts", maskPortable(facts)).put("summaries", maskPortable(summaries))
            .put("sessions", maskPortable(sessions)).put("projects", maskPortable(projects))
        return root.put("manifest", JSONObject().put("generation", id.toString()).put("sections", inventory(root)))
    }

    /** Filter copies only. Entry identifiers and links remain stable across backup/restore. */
    private fun maskPortable(value: Any): Any = when (value) {
        is JSONObject -> JSONObject().also { copied ->
            value.keys().forEach { key ->
                val item = value.get(key)
                copied.put(key, if (key == "id" || key == "contradicts") item else maskPortable(item))
            }
        }
        is JSONArray -> JSONArray().also { copied ->
            for (i in 0 until value.length()) copied.put(maskPortable(value.get(i)))
        }
        is String -> SecretFilter.mask(value)
        else -> value
    }

    /** SHA-256 over a stable typed encoding, independent of object field order or platform JSON escaping. */
    private fun sha(value: Any): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun emit(text: String) { digest.update(text.toByteArray(Charsets.UTF_8)) }
        fun item(v: Any) {
            when (v) {
                is JSONObject -> {
                    emit("{")
                    v.keys().asSequence().sorted().forEach { k -> item(k); item(v.get(k)) }
                    emit("}")
                }
                is JSONArray -> {
                    emit("[")
                    for (i in 0 until v.length()) item(v.get(i))
                    emit("]")
                }
                is String -> { emit("S${v.toByteArray(Charsets.UTF_8).size}:"); emit(v) }
                is Number -> { emit("N"); emit(JSONObject.numberToString(v)); emit(";") }
                is Boolean -> emit(if (v) "T" else "F")
                JSONObject.NULL -> emit("0")
                else -> error("Invalid backup value")
            }
        }
        item(value)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun inventory(root: JSONObject) = JSONObject().apply {
        sections.forEach { name ->
            val value = if (name == "summaries") root.getJSONObject(name) else root.getJSONArray(name)
            val count = if (value is JSONObject) value.length() else (value as JSONArray).length()
            put(name, JSONObject().put("count", count).put("sha256", sha(value)))
        }
    }

    /** Reject unverified generation metadata or missing sections before the restore opens any destination store. */
    fun read(text: String, encrypted: Boolean): JSONObject {
        val parser = JSONTokener(text)
        val root = parser.nextValue() as? JSONObject ?: error("not an Eagle memory file")
        require(parser.nextClean() == '\u0000' && root.optString("format") == FORMAT) { "not an Eagle memory file" }
        when (root.opt("version")) {
            // Readable legacy JSON files (and already-encrypted v1) remain importable; never produce another one.
            null, 1 -> {
                require(!root.has("manifest")) { "invalid legacy backup" }
                sections.filter(root::has).forEach { name ->
                    if (name == "summaries") root.getJSONObject(name) else root.getJSONArray(name)
                }
            }
            VERSION -> {
                require(encrypted && (root.opt("exported") as? Number)?.toLong()?.let { it >= 0 } == true)
                require(root.keys().asSequence().toSet() == (sections + listOf("format", "version", "exported", "manifest")).toSet())
                val manifest = root.getJSONObject("manifest")
                val id = manifest.getString("generation")
                require(UUID.fromString(id).toString() == id)
                val recorded = manifest.getJSONObject("sections")
                require(recorded.length() == sections.size)
                val measured = inventory(root)
                sections.forEach { name ->
                    val entry = recorded.getJSONObject(name)
                    val actual = measured.getJSONObject(name)
                    require(entry.length() == 2 && entry.opt("count") == actual.getInt("count") &&
                        entry.opt("sha256") == actual.getString("sha256")) { "backup manifest mismatch: $name" }
                }
            }
            else -> error("unsupported Eagle backup version")
        }
        return root
    }
}
