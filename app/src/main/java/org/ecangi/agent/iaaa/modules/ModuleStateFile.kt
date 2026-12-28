package org.ecangi.agent.iaaa.modules

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption

/** The owner's switches on disk. A decision that was lost is never replaced by a default: everything stays off. */
internal class ModuleStateFile(private val file: File, private val audit: ModuleAuditLog) {
    /** Modules the owner switched on or off himself: a default never overrides his choice. */
    val chosen = mutableSetOf<String>()
    private val lostMark = File(file.parentFile, file.name + ".lost")
    /** Set once he switched something off: a state file missing later is then a loss, not a new installation. */
    private val offMark = File(file.parentFile, file.name + ".off")
    /** True when an owner decision may be lost, so nothing defaults on. */
    @Volatile var lost = lostMark.exists()
        private set
    /** True while the last attempt to write the state to disk failed (the state in memory is still enforced). */
    @Volatile var durable = true
        private set
    val saved: MutableMap<String, Boolean> = read().also { if (lostMark.exists()) it.clear() }

    /** Written before the state itself: his "off" outlives the loss of the state file and of the audit log. */
    fun ownerSwitchedOff() { runCatching { file.parentFile?.mkdirs(); offMark.createNewFile() } }

    /** Never throws: a failed write does not prevent the revocation in memory or the cleanup that follows it. */
    fun save(byOwner: Boolean): Boolean {
        durable = try { write(); true } catch (_: Exception) { false }
        // An owner's decision that could not be saved must never come back from an older file: the next start finds
        // this mark and keeps everything off until he decides again.
        runCatching { if (durable) lostMark.delete() else if (byOwner) lostMark.createNewFile() }
        return durable
    }

    private fun read(): MutableMap<String, Boolean> {
        val result = mutableMapOf<String, Boolean>()
        if (!file.isFile) {
            // No file: a new installation, unless something shows that the owner had already decided.
            lost = lost || offMark.exists() || runCatching { decidedInAudit() }.getOrDefault(true)
            return result
        }
        try {
            val root = JSONObject(file.readText())
            root.optJSONArray(CHOSEN)?.let { a -> (0 until a.length()).forEach { chosen += a.optString(it) } }
                // Older file (before choices were kept): what the owner switched off himself is in the audit log.
                ?: runCatching { switches().forEach { chosen += it.module } }
            // The mark is newer than the file: the file may still say what an unsaved decision had changed.
            lost = root.optBoolean(LOST, false) || lostMark.exists()
            root.remove(LOST)
            root.keys().forEach { key -> if (key != CHOSEN) result[key] = root.optBoolean(key, false) }
        } catch (_: Exception) {
            // Unreadable state is not a new installation: the owner may have switched things off. Everything stays
            // off until he switches it on himself.
            lost = true
            result.clear()
        }
        return result
    }

    /** True when the audit log holds his "stop all"; a single module he switched off is only kept off itself. */
    private fun decidedInAudit(): Boolean {
        switches().associate { it.module to it.action }.forEach { (module, action) ->
            if (action == "disable") chosen += module }
        return audit.read(AUDIT_WINDOW).any { it.action == "stop_all" }
    }

    private fun switches() = audit.read(AUDIT_WINDOW).filter { it.action == "disable" || it.action == "enable" }

    private fun write() {
        file.parentFile?.mkdirs()
        val root = JSONObject()
        saved.forEach { (id, on) -> root.put(id, on) }
        root.put(CHOSEN, JSONArray(chosen.sorted())).put(LOST, lost)
        val temporary = File(file.parentFile, file.name + ".tmp")
        FileChannel.open(temporary.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE,
            StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS).use { out ->
            val bytes = ByteBuffer.wrap(root.toString().toByteArray(Charsets.UTF_8))
            while (bytes.hasRemaining()) out.write(bytes)
            out.force(true)
        }
        check(temporary.renameTo(file)) { "Cannot persist module state" }
    }

    private companion object {
        const val CHOSEN = "__owner_choices"
        const val LOST = "__state_lost"
        const val AUDIT_WINDOW = 500
    }
}
