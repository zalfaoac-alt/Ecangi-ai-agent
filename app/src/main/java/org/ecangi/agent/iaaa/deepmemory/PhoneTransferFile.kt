package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayOutputStream
import java.io.InputStream
import javax.crypto.AEADBadTagException

internal object PhoneTransferFile {
    const val MAX_BYTES = 32 * 1024 * 1024

    enum class Failure {
        PASSPHRASE_OR_AUTHENTICATION, INVALID_FILE, TOO_LARGE, RESTORE_PENDING,
        MEMORY_UNREADABLE, FILE_UNREADABLE, STORAGE_WRITE_FAILED
    }

    class Problem(val kind: Failure, val bytes: Int = 0, val lowerBound: Boolean = false, cause: Exception? = null) :
        Exception(kind.name, cause)

    inline fun <T> protect(kind: Failure, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Problem) {
        throw e
    } catch (e: Exception) {
        throw Problem(kind, cause = e)
    }

    fun read(context: Context, source: Uri): ByteArray = protect(Failure.FILE_UNREADABLE) {
        requireNotNull(context.contentResolver.openInputStream(source)).use(::boundedRead)
    }

    private fun boundedRead(input: InputStream): ByteArray {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        while (true) {
            val n = input.read(buffer)
            if (n == -1) return out.toByteArray()
            check(n > 0) { "Could not read transfer file" }
            val observed = out.size() + n
            if (observed > MAX_BYTES) throw Problem(Failure.TOO_LARGE, observed, lowerBound = true)
            out.write(buffer, 0, n)
        }
    }

    fun parse(bytes: ByteArray, pass: CharArray?): MemoryRestoreInput = protect(Failure.INVALID_FILE) {
        require(MemoryCrypto.isBackup(bytes)) { "Not an encrypted Eagle archive" }
        val plaintext = try {
            MemoryCrypto.openBackup(requireNotNull(pass), bytes)
        } catch (e: IllegalArgumentException) {
            // With EGB1, a valid-looking archive and a wrong password also fail authentication
            // when only ciphertext changed. Do not pretend the two cases are distinguishable.
            if (e.cause is AEADBadTagException) throw Problem(Failure.PASSPHRASE_OR_AUTHENTICATION, cause = e)
            throw e
        }
        MemoryRestoreInput.parse(String(plaintext, Charsets.UTF_8))
    }

    fun seal(json: String, pass: CharArray): ByteArray {
        val clear = json.toByteArray(Charsets.UTF_8)
        if (clear.size >= MAX_BYTES) throw Problem(Failure.TOO_LARGE, clear.size, lowerBound = true)
        require(pass.size >= 8)
        MemoryRestoreInput.parse(json)
        val salt = MemoryCrypto.newSalt()
        val sealed = MemoryCrypto.sealBackup(MemoryCrypto.passphraseKey(pass, salt), salt, clear)
        if (sealed.size > MAX_BYTES) throw Problem(Failure.TOO_LARGE, sealed.size)
        return sealed
    }

    fun write(context: Context, target: Uri, pass: CharArray, json: String) {
        val bytes = protect(Failure.MEMORY_UNREADABLE) { seal(json, pass) }
        protect(Failure.STORAGE_WRITE_FAILED) {
            val resolver = context.contentResolver
            requireNotNull(resolver.openOutputStream(target, "wt")).use { it.write(bytes) }
            val reopened = requireNotNull(resolver.openInputStream(target)).use(MemoryBackupSlots::boundedRead)
            check(bytes.contentEquals(reopened)) { "Transfer file could not be verified" }
        }
    }
}
