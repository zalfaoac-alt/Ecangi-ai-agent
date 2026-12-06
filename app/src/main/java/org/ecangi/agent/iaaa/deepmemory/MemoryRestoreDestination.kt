package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.nio.file.Files

/** Read-only preflight. Restore must not invoke store-specific repair while inspecting the destination. */
internal object MemoryRestoreDestination {
    private data class Store(val path: String, val section: String, val legacyAtomicFile: Boolean = false)
    private val stores = listOf(
        Store("deepmemory/facts.json", "facts"),
        Store("deepmemory/summaries.json", "summaries"),
        Store("chat_sessions.json", "sessions", legacyAtomicFile = true),
        Store("projects.json", "projects")
    )

    fun verify(root: File) {
        for (spec in stores) {
            val file = File(root, spec.path)
            try {
                val raw = primary(file, spec.legacyAtomicFile) ?: continue
                val value = if (spec.section == "facts" && raw is JSONObject) raw.getJSONArray("facts") else raw
                MemoryRestoreInput.parse(JSONObject().put("format", "eagle-memory")
                    .put(spec.section, value).toString())
            } catch (e: Exception) {
                throw SecureJson.Damaged("Cannot verify local ${spec.section}; existing files were not replaced.", e)
            }
        }
    }

    private fun primary(file: File, legacyAtomicFile: Boolean): Any? {
        // Unified vault: verify the stored record itself; a record set aside needs separate review, like a ".damaged-" file.
        SecureJson.storedBytes(file)?.let { return parsed(SecureJson.decode(it)) }
        // Set aside and not decided by the owner: storedBytes already refused. Decided (restore counts): an empty authority.
        check((SecureJson.lastAsideAt(file) ?: 0) <= SecureJson.acknowledgedAt) { "local recovery copy needs separate review" }
        if (!SecureJson.legacyReadable(file)) return null   // after migration no old file is a destination to verify
        fun absent(suffix: String) = Files.notExists(File(file.path + suffix).toPath())
        // AtomicFile.openRead can replace the primary with .bak, so verify neither as safe here.
        check(!legacyAtomicFile || absent(".bak")) { "unresolved history backup" }
        if (Files.notExists(file.toPath())) {
            check(listOf(".prev", ".tmp", ".prev.tmp", ".new").all(::absent)) { "local primary is missing" }
            val parent = checkNotNull(file.parentFile)
            if (!Files.notExists(parent.toPath())) {
                val names = checkNotNull(parent.list()) { "local store directory is not readable" }
                check(names.none { it.startsWith("${file.name}.damaged-") || it.startsWith("${file.name}.lost-key-") }) {
                    "local recovery copy needs separate review"
                }
            }
            return null
        }
        check(file.isFile) { "local primary is not a regular file" }
        return parsed(SecureJson.decode(file.inputStream().use(MemoryBackupSlots::boundedRead)))
    }

    private fun parsed(text: String): Any {
        val reader = JSONTokener(text)
        val value = reader.nextValue()
        check((value is JSONObject || value is JSONArray) && reader.nextClean() == '\u0000') { "invalid local primary" }
        return value
    }
}
