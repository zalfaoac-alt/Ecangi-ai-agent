package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import java.io.FileOutputStream

/**
 * How memory files are read and written: sealed with the phone's key, replaced in one atomic step, with the
 * previous good version kept beside it (".prev", also sealed). An older plain file is read once and sealed on the
 * next write (migration). A file that cannot be opened is never replaced silently: the caller is told.
 */
object SecureJson {
    class Damaged(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** Pure-ish: the text inside [bytes] (sealed or legacy plain). */
    fun decode(bytes: ByteArray): String {
        if (!MemoryCrypto.isSealed(bytes)) return String(bytes, Charsets.UTF_8)
        val key = DeviceKey.get() ?: throw Damaged("memory is encrypted but this phone's key is unavailable")
        return try { String(MemoryCrypto.open(key, bytes), Charsets.UTF_8) } catch (e: Exception) { throw Damaged("cannot open memory file", e) }
    }

    fun encode(text: String): ByteArray = text.toByteArray(Charsets.UTF_8).let { plain -> DeviceKey.get()?.let { MemoryCrypto.seal(it, plain) } ?: plain }

    /** null = no file yet. Falls back to the previous good version; throws [Damaged] when neither opens. */
    fun read(file: File, parse: (String) -> Unit) {
        val prev = File(file.path + ".prev")
        if (!file.exists() && !prev.exists()) return
        val first = runCatching { parse(decode(file.readBytes())) }
        if (first.isSuccess) return
        val second = if (prev.exists()) runCatching { parse(decode(prev.readBytes())) } else Result.failure(first.exceptionOrNull()!!)
        if (second.isSuccess) { recovered = file.path; return }
        throw Damaged("memory file ${file.name} cannot be read", first.exceptionOrNull())
    }

    /** The last file that had to fall back to its previous version (shown to the owner). */
    @Volatile var recovered: String? = null

    fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        // Never overwrite something that cannot be read right now (key unavailable or lost, damaged bytes).
        if (DeviceKey.lost) throw Damaged("the phone's memory key is gone: restore from the passphrase backup")
        if (file.exists() && file.length() > 0) {
            val old = file.readBytes()
            if (MemoryCrypto.isSealed(old) && runCatching { decode(old) }.isFailure) {
                // Key unavailable right now: never overwrite. Key fine but these bytes are broken: set them aside, go on.
                if (DeviceKey.get() == null) throw Damaged("refusing to overwrite unreadable ${file.name}")
                file.renameTo(File(file.path + ".damaged-" + System.currentTimeMillis()))
            }
        }
        if (file.exists()) runCatching {   // keep the previous good version, never in plain text once a key exists
            val old = file.readBytes()
            val sealed = if (MemoryCrypto.isSealed(old)) old else encode(String(old, Charsets.UTF_8))
            atomicWrite(File(file.path + ".prev"), sealed)
        }
        atomicWrite(file, encode(text))
    }

    private fun atomicWrite(file: File, bytes: ByteArray) {
        val tmp = File(file.path + ".tmp")
        FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
        java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }
}
