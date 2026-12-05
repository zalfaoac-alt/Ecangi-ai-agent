package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

/**
 * Moves every routed memory file into the vault in ONE transaction, then checks each record reads back to the same
 * text, and only then renames the old files (".migrated-…", never deleted). Without the phone's key nothing moves:
 * the old files keep working through the legacy path until the next start. A file that cannot be read is left for its
 * own recovery path; it is never guessed or emptied.
 */
object VaultMigration {
    fun run(vault: EagleVault): Set<String> {
        if (DeviceKey.lost || DeviceKey.get() == null) return emptySet()
        val sealed = linkedMapOf<String, ByteArray>()
        val texts = HashMap<String, String>()
        for (name in VaultRouting.ROUTED) {
            if (vault.load(name) != null) continue
            val file = File(vault.root, name)
            val text = candidates(file).firstNotNullOfOrNull { f ->
                if (!f.isFile) null else runCatching { SecureJson.decode(f.readBytes()) }.getOrNull()?.takeIf(::wellFormed)
            } ?: continue
            sealed[name] = SecureJson.encode(text)
            texts[name] = text
        }
        if (sealed.isEmpty()) return emptySet()
        vault.storeAll(sealed)
        sealed.keys.forEach { name ->
            val back = vault.load(name)?.body ?: error("vault lost $name during migration")
            check(SecureJson.decode(back) == texts[name]) { "vault read-back differs for $name" }
        }
        sealed.keys.forEach { SecureJson.retireLegacy(File(vault.root, it)) }
        return sealed.keys
    }

    /** AtomicFile keeps the last complete copy in ".bak" while a write is unfinished, so it is preferred when present. */
    private fun candidates(file: File): List<File> {
        val bak = File(file.path + ".bak")
        return if (bak.exists()) listOf(bak, file) else listOf(file, File(file.path + ".prev"))
    }

    private fun wellFormed(text: String): Boolean = runCatching {
        val reader = JSONTokener(text)
        val value = reader.nextValue()
        (value is JSONObject || value is JSONArray) && reader.nextClean() == '\u0000'
    }.getOrDefault(false)
}
