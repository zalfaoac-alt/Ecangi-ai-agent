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
    /**
     * The migration-completeness contract (C1-AUD-05). [complete] only when the key was there and every old record
     * found
     * was moved; an old record that exists but cannot be read is [unresolved]: it stays where it is, is never written
     * over, and keeps the migration open (it is retried at every start) until it is readable or the owner gives it up.
     */
    data class Outcome(val imported: Set<String>, val unresolved: Set<String>, val keyReady: Boolean) {
        val complete get() = keyReady && unresolved.isEmpty()
    }

    fun run(vault: EagleVault, importAllowed: Boolean = true): Set<String> = migrate(vault, importAllowed).imported

    fun migrate(vault: EagleVault, importAllowed: Boolean = true): Outcome {
        if (DeviceKey.lost || DeviceKey.get() == null) return Outcome(emptySet(), emptySet(), keyReady = false)
        reconcileLeftovers(vault)
        if (!importAllowed) { keepStrays(vault); return Outcome(emptySet(), emptySet(), keyReady = true) }
        val sealed = linkedMapOf<String, ByteArray>()
        val texts = HashMap<String, String>()
        val unresolved = linkedSetOf<String>()
        for (name in VaultRouting.ROUTED) {
            if (vault.load(name) != null) continue
            val file = File(vault.root, name)
            if (VaultRouting.companions(file).none { it.exists() }) continue
            // A .prev is an older snapshot, not a current authority. Keep both for an explicit recovery decision.
            // The existing .bak rule remains: it is the last complete AtomicFile write, not a history snapshot.
            val text = candidates(file).filterNot { it.path == file.path + ".prev" }.firstNotNullOfOrNull { f ->
                if (!f.isFile) null else runCatching { SecureJson.decode(f.readBytes()) }.getOrNull()?.takeIf(::wellFormed)
            }
            if (text == null) { unresolved += name; continue }
            sealed[name] = SecureJson.encode(text)
            texts[name] = text
        }
        if (sealed.isEmpty()) return Outcome(emptySet(), unresolved, keyReady = true)
        vault.storeAll(sealed)
        sealed.keys.forEach { name ->
            val back = vault.load(name)?.body ?: error("vault lost $name during migration")
            check(SecureJson.decode(back) == texts[name]) { "vault read-back differs for $name" }
        }
        sealed.keys.forEach { SecureJson.retireLegacy(File(vault.root, it)) }
        return Outcome(sealed.keys, unresolved, keyReady = true)
    }

    /**
     * Old files still beside a record the vault already holds (the process stopped between the vault commit and the
     * renaming, GPT directive art. 5.3). The same content is simply retired; different content is never used and never
     * lost: it is kept as ".conflict-…" (sealed) and the owner is told.
     */
    private fun reconcileLeftovers(vault: EagleVault) {
        for (name in VaultRouting.ROUTED) {
            val row = vault.load(name) ?: continue
            val file = File(vault.root, name)
            if (VaultRouting.companions(file).none { it.exists() }) continue
            val stored = runCatching { SecureJson.decode(row.body) }.getOrNull()
            val old = candidates(file).firstNotNullOfOrNull { f ->
                if (!f.isFile) null else runCatching { SecureJson.decode(f.readBytes()) }.getOrNull()
            }
            if (stored != null && old == stored) SecureJson.retireLegacy(file)
            else { SecureJson.retireLegacy(file, ".conflict-" + System.currentTimeMillis()); SecureJson.setAside = name }
        }
    }

    /**
     * C1-AUD-01: after the migration completed, an old file that reappears where the vault holds no record is never
     * imported (it could bring back deleted or replaced memory). It is kept, sealed, as ".conflict-…" and the owner
     * told.
     */
    private fun keepStrays(vault: EagleVault) {
        for (name in VaultRouting.ROUTED) {
            if (vault.load(name) != null) continue
            val file = File(vault.root, name)
            if (VaultRouting.companions(file).none { it.exists() }) continue
            SecureJson.retireLegacy(file, ".conflict-" + System.currentTimeMillis()); SecureJson.setAside = name
        }
    }

    /** Seals any kept old copy that is still plain text (copies kept by earlier versions included). */
    fun sealRetired(root: File) {
        for (name in VaultRouting.ROUTED) {
            val f = File(root, name)
            f.parentFile?.listFiles()?.filter { it.name.startsWith(f.name + ".") &&
                (".migrated-" in it.name || ".conflict-" in it.name) }?.forEach { SecureJson.sealInPlace(it) }
        }
    }

    /** AtomicFile keeps the last complete copy in ".bak" while a write is unfinished, so it is preferred when present. */
    private fun candidates(file: File): List<File> {
        val bak = File(file.path + ".bak")
        return if (bak.exists()) listOf(bak, file) else listOf(file, File(file.path + ".prev"))
    }

    internal fun wellFormed(text: String): Boolean = runCatching {
        val reader = JSONTokener(text)
        val value = reader.nextValue()
        (value is JSONObject || value is JSONArray) && reader.nextClean() == '\u0000'
    }.getOrDefault(false)
}
