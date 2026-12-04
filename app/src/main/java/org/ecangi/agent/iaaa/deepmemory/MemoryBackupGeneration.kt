package org.ecangi.agent.iaaa.deepmemory

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID

/** The only destination write path: stage a fresh object, verify, rename, and verify the final name again. */
internal object MemoryBackupGeneration {
    const val MAX_BYTES = 32 * 1024 * 1024

    data class Document(val id: String, val name: String)

    interface Directory {
        fun documents(): List<Document>
        fun create(name: String): String
        fun write(id: String, bytes: ByteArray)
        fun read(id: String, limit: Int): ByteArray
        fun rename(id: String, name: String): String
        fun remove(id: String)
    }

    fun publish(folder: Directory, id: UUID, exported: Long, sealed: ByteArray): String {
        require(sealed.isNotEmpty() && sealed.size <= MAX_BYTES)
        val stem = "Eagle-memory-${exported}-$id"
        val pendingName = "$stem.pending"
        val name = "$stem.eagle"
        val before = folder.documents()
        val existing = before.mapTo(mutableSetOf()) { it.id }
        fun consistentListing(): List<Document> = folder.documents().also { rows ->
            require(rows.containsAll(before)) { "the destination changed while publishing the backup" }
        }
        require(before.none { it.name == name || it.name == pendingName }) { "backup generation already exists" }
        var pending: String? = null
        var final: String? = null
        try {
            val staged = folder.create(pendingName)
            require(staged !in existing) { "storage did not return a new backup document" }
            pending = staged
            require(consistentListing().singleOrNull { it.id == staged }?.name == pendingName) { "storage did not stage the requested document" }
            folder.write(staged, sealed)
            require(folder.read(staged, sealed.size).contentEquals(sealed)) { "staged backup did not verify" }

            // No existing file is passed to write or rename; providers without safe rename are refused.
            val ready = consistentListing()
            require(ready.singleOrNull { it.id == staged }?.name == pendingName && ready.none { it.name == name })
            val published = folder.rename(staged, name)
            require(published !in existing) { "storage returned an existing backup instead of the new generation" }
            final = published
            val after = consistentListing()
            require(after.count { it.name == name } == 1 && after.singleOrNull { it.id == published }?.name == name)
            require(folder.read(published, sealed.size).contentEquals(sealed)) { "published backup did not verify" }
            return name
        } catch (e: Exception) {
            // Only erase documents positively identified as ours. Never prune or touch an earlier generation here.
            listOfNotNull(final, pending).distinct().filter { it !in existing }.forEach { fresh ->
                runCatching {
                    if (folder.documents().any { it.id == fresh && (it.name == pendingName || it.name == name) })
                        folder.remove(fresh)
                }
            }
            throw e
        }
    }

    fun readBounded(input: InputStream, limit: Int = MAX_BYTES): ByteArray {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream(minOf(limit, buffer.size))
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            check(n <= limit - out.size()) { "backup exceeds allowed size" }
            out.write(buffer, 0, n)
        }
    }
}
