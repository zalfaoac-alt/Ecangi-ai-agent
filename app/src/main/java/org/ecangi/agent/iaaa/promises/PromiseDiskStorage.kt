package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.deepmemory.EvidenceOrder
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import java.io.File

/** Encrypted file I/O; the PromiseStore holds its existing lock across these operations. */
internal class PromiseDiskStorage(private val file: File) {
    fun read(): List<PromiseRecord> {
        val existed = SecureJson.exists(file)
        if (!existed) ensureNotDisplaced()
        var records: List<PromiseRecord>? = null
        SecureJson.read(file) { records = PromiseStore.decode(JSONArray(it)) }
        return records ?: if (existed) throw SecureJson.Damaged("Promises storage could not be read") else emptyList()
    }

    fun ensureNotDisplaced() {
        if (!SecureJson.restoreCaller() && hasDisplacedCopies()) {
            throw SecureJson.Damaged("Promises were set aside; restore from an approved backup")
        }
    }
    private fun hasDisplacedCopies(): Boolean {
        val dir = checkNotNull(file.parentFile)
        if (!dir.exists()) return false
        val prefixes = listOf("", ".prev", ".tmp", ".prev.tmp", ".bak", ".new").flatMap { companion ->
            listOf(".damaged-", ".lost-key-").map { suffix -> file.name + companion + suffix }
        }
        val names = dir.list() ?: throw SecureJson.Damaged("Promises storage directory could not be read")
        return names.any { name -> prefixes.any(name::startsWith) }
    }

    fun ensureWritable() {
        if ((SecureJson.restoring || SecureJson.restoreHeld) && !SecureJson.restoreCaller()) {
            throw SecureJson.Damaged("A memory restore is incomplete; promises were not changed")
        }
    }

    fun write(records: List<PromiseRecord>, beforeWrite: () -> Unit = {}) {
        ensureWritable()
        val payload = PromiseStore.encode(records).toString()
        val primaryNeedsMoving = file.exists() && !validCopy(file)
        if (primaryNeedsMoving) {
            // Preserve a previous copy with a valid promise schema.
            val previous = File(file.path + ".prev")
            if (!validCopy(previous)) throw SecureJson.Damaged("No readable copy of promises; nothing was written")
        }
        // Admission follows validation, encoding and previous-copy checks.
        beforeWrite()
        EvidenceOrder.changing(PromiseStore.revision) {
            if (primaryNeedsMoving) SecureJson.moveAside(file, ".damaged-" + System.currentTimeMillis())
            SecureJson.write(file, payload)
        }
        org.ecangi.agent.iaaa.notice.NoticeCare.changed()
    }

    fun validateJson(body: String) { PromiseStore.decode(JSONArray(body)) }
    private fun validCopy(copy: File): Boolean = try {
        validateJson(SecureJson.decode(copy.readBytes()))
        true
    } catch (_: Exception) { false }
}
