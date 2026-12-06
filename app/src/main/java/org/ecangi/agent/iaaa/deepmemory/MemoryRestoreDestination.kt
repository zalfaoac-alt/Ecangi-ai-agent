package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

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

    /** Snapshots for export use only the committed, validated primaries. A fallback is safe for
     * local viewing, not for replacing two good remote backup generations on consecutive exports. */
    fun snapshotForExport(root: File, legacyHistoryPresent: Boolean): MemoryRestoreInput {
        check(Files.isDirectory(root.toPath(), LinkOption.NOFOLLOW_LINKS)) { "local memory directory unavailable" }
        val manifest = JSONObject().put("format", "eagle-memory")
        for (spec in stores) {
            val file = File(root, spec.path)
            if (!exportSourcePresent(file)) {
                check(spec.section != "sessions" || !legacyHistoryPresent) { "legacy chat has not been migrated" }
                continue
            }
            val raw = decodePrimary(file, strict = true)
            val records = if (spec.section != "facts") raw else when (raw) {
                is JSONArray -> raw.apply { // The original local array marks no status; preserve its legacy meaning.
                    for (i in 0 until length()) getJSONObject(i).let {
                        if (!it.has("status")) it.put("status", FactStore.Status.CONFIRMED.name)
                    }
                }
                is JSONObject -> {
                    require(raw.opt("version") == FactStore.SCHEMA)
                    raw.getJSONArray("facts")
                }
                else -> error("invalid facts")
            }
            manifest.put(spec.section, records)
        }
        for (name in listOf("sovereign_memory.json", "sovereign_memory_trash.json"))
            exportSourcePresent(File(root, name))
        if (manifest.length() == 1) manifest.put("facts", JSONArray()) // genuinely empty, including first use
        return MemoryRestoreInput.parse(manifest.toString())
    }

    private fun exportSourcePresent(file: File): Boolean {
        fun absent(f: File) = Files.notExists(f.toPath(), LinkOption.NOFOLLOW_LINKS)
        fun sidecar(suffix: String) = File(file.path + suffix)
        val parent = requireNotNull(file.parentFile)
        val names = if (absent(parent)) emptyArray() else checkNotNull(parent.list())
        // Quarantine evidence still matters if normal use has since created a fresh primary.
        check(names.none { it.startsWith(file.name + ".") && (".damaged-" in it || ".lost-key-" in it) })
        check(listOf(".tmp", ".prev.tmp", ".new", ".bak").all { absent(sidecar(it)) })
        if (absent(file)) {
            check(absent(sidecar(".prev")))
            return false
        }
        check(Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS))
        return true
    }

    private fun primary(file: File, legacyAtomicFile: Boolean): Any? {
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
        return decodePrimary(file, strict = false)
    }

    private fun decodePrimary(file: File, strict: Boolean): Any {
        val text = SecureJson.decode(file.inputStream().use(MemoryBackupSlots::boundedRead))
        if (strict) check('\u0000' !in text)
        val reader = JSONTokener(text)
        val value = reader.nextValue()
        check((value is JSONObject || value is JSONArray) && reader.nextClean() == '\u0000' &&
            (!strict || !reader.more())) { "invalid local primary" }
        return value
    }
}
