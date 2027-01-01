package org.ecangi.agent.iaaa

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** Metadata-only ledger. Production callers must pass Context.filesDir, never external storage. */
class SourceLedger(
    privateFilesDir: File,
    private val memoryOnly: Boolean = false,
    private val epochSeconds: () -> Long = { System.currentTimeMillis() / 1000L }
) {
    data class Entry(
        val sourceId: String,
        val url: String,
        val fetchedAt: Long,
        val httpCode: Int,
        val contentHash: String,
        val contentLength: Int,
        /** C5.1: the page's declared title, language, dates, author, publisher and canonical address (local only). */
        val meta: Map<String, String> = emptyMap()
    )

    private val directory = privateFilesDir.canonicalFile
    private val file = File(directory, "source_ledger.json")
    private var memoryEntries = emptyList<Entry>()

    companion object {
        // Serialize all ledger operations, including separate readers sharing a directory.
        private val lock = Any()
        private const val HEX = "0123456789abcdef"

        internal fun sha256(text: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            return buildString(64) {
                for (byte in bytes) {
                    val value = byte.toInt() and 0xff
                    append(HEX[value ushr 4])
                    append(HEX[value and 15])
                }
            }
        }
    }

    /** No file write for a failure. The hash covers the full normalized extracted text, before clipping. */
    fun record(page: SafePublicPageFetcher.Page): Entry? {
        if (!page.success) return null
        return synchronized(lock) {
            val records = readEntries().toMutableList()
            val hash = requireNotNull(page.contentHash) { "Missing full extracted content hash" }
            check(hash.length == 64 && hash.all { it in HEX }) { "Invalid SHA-256" }
            // Identical URL and full content keep the existing ID and metadata.
            records.firstOrNull { it.url == page.url && it.contentHash == hash }?.let {
                return@synchronized it
            }
            var id = UUID.randomUUID().toString()
            while (records.any { it.sourceId == id }) id = UUID.randomUUID().toString()
            val entry = Entry(id, page.url, epochSeconds(), page.httpCode, hash, page.contentLength, page.meta)
            records.add(entry)
            writeEntries(records)
            entry
        }
    }

    fun list(): List<Entry> = synchronized(lock) { readEntries() }

    /** EAG-014 restore: adds sources this phone lacks (same URL and content hash = same source). Unreadable ledger throws. */
    fun mergeFrom(incoming: List<Entry>): Int = synchronized(lock) {
        val records = readEntries().toMutableList()
        var added = 0
        incoming.forEach { e ->
            if (records.none { it.url == e.url && it.contentHash == e.contentHash }) {
                var id = e.sourceId
                while (records.any { it.sourceId == id }) id = UUID.randomUUID().toString()
                records.add(e.copy(sourceId = id)); added++
            }
        }
        if (added > 0) writeEntries(records)
        added
    }

    fun delete(sourceId: String): Boolean = synchronized(lock) {
        val records = readEntries()
        val remaining = records.filterNot { it.sourceId == sourceId }
        if (remaining.size == records.size) false
        else {
            writeEntries(remaining)
            true
        }
    }

    private fun readEntries(): List<Entry> {
        if (memoryOnly) return memoryEntries
        val bytes = org.ecangi.agent.iaaa.deepmemory.SecureJson.storedBytes(file) ?: if (org.ecangi.agent.iaaa.deepmemory.SecureJson.legacyReadable(file) && file.exists()) file.readBytes() else return emptyList()
        val json = JSONArray(org.ecangi.agent.iaaa.deepmemory.SecureJson.decode(bytes))   // sealed (the pages he looked up)
        return List(json.length()) { index ->
            val row = json.getJSONObject(index)
            Entry(
                row.getString("sourceId"), row.getString("url"), row.getLong("fetchedAt"),
                row.getInt("httpCode"), row.getString("contentHash"), row.getInt("contentLength"),
                row.optJSONObject("meta")?.let { m -> m.keys().asSequence().associateWith { m.optString(it) } } ?: emptyMap()
            )
        }
    }

    /** Commit only complete JSON. Corrupt or unreadable ledgers are not silently overwritten. */
    private fun writeEntries(entries: List<Entry>) {
        if (memoryOnly) { memoryEntries = entries.toList(); return }
        val json = JSONArray()
        for (entry in entries) {
            json.put(JSONObject()
                .put("sourceId", entry.sourceId)
                .put("url", entry.url)
                .put("fetchedAt", entry.fetchedAt)
                .put("httpCode", entry.httpCode)
                .put("contentHash", entry.contentHash)
                .put("contentLength", entry.contentLength)
                .apply { if (entry.meta.isNotEmpty()) put("meta", JSONObject(entry.meta)) })
        }
        if (org.ecangi.agent.iaaa.deepmemory.SecureJson.storeSealed(file, org.ecangi.agent.iaaa.deepmemory.SecureJson.encode(json.toString()))) return   // unified vault
        check(directory.isDirectory) { "App private directory unavailable" }
        val temporary = File.createTempFile("source-ledger-", ".tmp", directory)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(org.ecangi.agent.iaaa.deepmemory.SecureJson.encode(json.toString()))
                output.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }
}
