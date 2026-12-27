package org.ecangi.agent.iaaa.deepmemory

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Authenticated encryption (AES-256-GCM) for everything Eagle remembers. Two sealed formats:
 * - "EGM1": on the phone, with a key that never leaves Android Keystore ([DeviceKey]).
 * - "EGB1": the phone-transfer file and older backups, with a key derived from one passphrase (PBKDF2-HMAC-SHA256),
 *   so the file opens on a new phone with the passphrase and nowhere without it.
 * - "EGB2": the automatic backup ([BackupEnvelope]), opened by any one of the owner's recovery credentials.
 * A wrong key, a wrong passphrase or a changed byte makes opening fail; nothing is ever read half-way.
 */
object MemoryCrypto {
    private val DEVICE = "EGM1".toByteArray()
    private val BACKUP = "EGB1".toByteArray()
    const val ITERATIONS = 120_000
    private const val TAG_BITS = 128

    fun isSealed(b: ByteArray) = b.size > 5 && b.copyOf(4).contentEquals(DEVICE)
    private val singleKey = { b: ByteArray -> b.size > 40 && b.copyOf(4).contentEquals(BACKUP) }
    /** Either encrypted backup format. */
    fun isBackup(b: ByteArray) = singleKey(b) || BackupEnvelope.isEnvelope(b)

    fun seal(key: SecretKey, plain: ByteArray): ByteArray = KeyRefused.asking {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val iv = c.iv
        DEVICE + byteArrayOf(iv.size.toByte()) + iv + c.doFinal(plain)
    }

    fun open(key: SecretKey, data: ByteArray): ByteArray {
        require(isSealed(data)) { "not sealed" }
        val n = data[4].toInt()
        require(n > 0 && data.size >= 5 + n + TAG_BITS / Byte.SIZE_BITS) { "cut short" }
        return KeyRefused.asking {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, data, 5, n))
            c.doFinal(data, 5 + n, data.size - 5 - n)
        }
    }

    fun newSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    fun passphraseKey(pass: CharArray, salt: ByteArray, iterations: Int = ITERATIONS): SecretKey {
        val spec = PBEKeySpec(pass, salt, iterations, 256)
        try { return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES") }
        finally { spec.clearPassword() }
    }

    /** Backup header (format, iterations, salt) is authenticated together with the content. */
    fun sealBackup(key: SecretKey, salt: ByteArray, plain: ByteArray, iterations: Int = ITERATIONS): ByteArray {
        val header = BACKUP + ByteBuffer.allocate(4).putInt(iterations).array() + salt
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key); updateAAD(header) }
        val iv = c.iv
        return header + byteArrayOf(iv.size.toByte()) + iv + c.doFinal(plain)
    }

    data class BackupHeader(val iterations: Int, val salt: ByteArray)

    fun backupHeader(data: ByteArray): BackupHeader {
        require(singleKey(data)) { "not an Eagle backup" }
        return BackupHeader(ByteBuffer.wrap(data, 4, 4).int, data.copyOfRange(8, 24))
    }

    fun openBackup(pass: CharArray, data: ByteArray): ByteArray {
        if (BackupEnvelope.isEnvelope(data)) return BackupEnvelope.open(pass, data).plain
        val h = backupHeader(data)
        require(h.iterations in 10_000..5_000_000) { "damaged backup header" }
        return openBackupWithKey(passphraseKey(pass, h.salt, h.iterations), data)
    }

    internal fun openBackupWithKey(key: SecretKey, data: ByteArray): ByteArray {
        require(singleKey(data)) { "not an Eagle backup" }
        val n = data[24].toInt()
        require(n in 12..16 && data.size >= 25 + n + TAG_BITS / 8) { "damaged backup nonce or ciphertext" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, data, 25, n))
        c.updateAAD(data, 0, 24)
        return try { c.doFinal(data, 25 + n, data.size - 25 - n) }
        catch (e: javax.crypto.AEADBadTagException) { throw IllegalArgumentException("wrong passphrase or damaged backup", e) }
    }
}
