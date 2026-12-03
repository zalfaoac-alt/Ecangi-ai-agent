package org.ecangi.agent.iaaa.documents

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest

/** Write and verify out of sight; the final name is installed atomically and cannot replace an existing file. */
internal object AtomicOutput {
    data class Proof(val bytes: Long, val sha256: String)

    fun <T> stage(directory: File, block: (File) -> T): T {
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "Output directory unavailable" }
        val scratch = File(directory.canonicalFile, ".staging")
        check((scratch.isDirectory || scratch.mkdir() || scratch.isDirectory) && scratch.canonicalFile == scratch) {
            "Staging directory unavailable"
        }
        val staging = File.createTempFile("pending-", ".tmp", scratch)
        return try { block(staging) } finally { runCatching { Files.deleteIfExists(staging.toPath()) } }
    }

    fun proof(staging: File, checkActive: () -> Unit): Proof {
        FileOutputStream(staging, true).use { it.fd.sync() }
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        staging.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                checkActive()
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
                size += read
            }
        }
        require(size > 0) { "Output is empty" }
        return Proof(size, digest.digest().joinToString("") { "%02x".format(it) })
    }

    fun publish(staging: File, destination: File, checkActive: () -> Unit) {
        check(staging.canonicalFile.parentFile == File(destination.parentFile!!.canonicalFile, ".staging"))
        checkActive()
        // A single filesystem operation: neither check-then-write nor atomic replacement is acceptable here.
        // If this filesystem cannot link, fail closed without exposing an incomplete or overwritten file.
        Files.createLink(destination.toPath(), staging.toPath())
    }
}
