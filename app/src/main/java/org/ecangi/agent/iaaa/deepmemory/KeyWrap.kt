package org.ecangi.agent.iaaa.deepmemory

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The independent secrets that can open one backup. Losing one leaves the others working. */
internal enum class Credential {
    PASSPHRASE, CODE_ONE, CODE_TWO;

    /** The number in the file; the order of these names never changes. */
    val code get() = ordinal + 1
    val written get() = this != PASSPHRASE
}

/** Wraps the backup key under one credential (PBKDF2-HMAC-SHA256, then AES-256-GCM). */
internal object KeyWrap {
    const val SALT_BYTES = 16
    const val IV_BYTES = 12
    const val TAG_BYTES = 16
    private const val KEY_BYTES = 32
    const val WRAPPED_BYTES = IV_BYTES + KEY_BYTES + TAG_BYTES
    private const val CIPHER = "AES/GCM/NoPadding"
    /** OWASP's 2023 figure for a chosen passphrase. A recovery code is random, so the older count is ample for it. */
    const val PASSPHRASE_ROUNDS = 600_000
    private const val FEWEST_ROUNDS = 10_000
    private const val MOST_ROUNDS = 5_000_000
    val allowedRounds = FEWEST_ROUNDS..MOST_ROUNDS

    class Slot(val credential: Credential, val iterations: Int, val salt: ByteArray, val wrapped: ByteArray)
    /** The PBKDF2 result with what is needed to compute it again. */
    class Derived(val key: SecretKey, val salt: ByteArray, val rounds: Int)

    fun random(size: Int): ByteArray = ByteArray(size).also { SecureRandom().nextBytes(it) }
    fun newKey(): SecretKey = SecretKeySpec(random(KEY_BYTES), "AES")

    fun gcm(mode: Int, key: SecretKey, iv: ByteArray, bound: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance(CIPHER).run {
            init(mode, key, GCMParameterSpec(TAG_BYTES * Byte.SIZE_BITS, iv))
            updateAAD(bound)
            doFinal(data)
        }

    /** A wrapped key belongs to one backup set and one credential; moved elsewhere it does not open. */
    private fun bound(id: ByteArray, credential: Credential, rounds: Int, salt: ByteArray): ByteArray =
        "EGB2".toByteArray(Charsets.US_ASCII) + id + credential.code.toByte() +
            ByteBuffer.allocate(Int.SIZE_BYTES).putInt(rounds).array() + salt

    fun derive(credential: Credential, secret: CharArray): Derived {
        val rounds = if (credential.written) MemoryCrypto.ITERATIONS else PASSPHRASE_ROUNDS
        val salt = random(SALT_BYTES)
        return Derived(MemoryCrypto.passphraseKey(secret, salt, rounds), salt, rounds)
    }

    fun derive(slot: Slot, secret: CharArray): SecretKey =
        MemoryCrypto.passphraseKey(secret, slot.salt, slot.iterations)

    fun wrap(id: ByteArray, credential: Credential, secret: CharArray, key: SecretKey): Slot =
        wrap(id, credential, derive(credential, secret), key)

    /** An older passphrase, already derived, keeps working without being asked for again. */
    fun wrap(id: ByteArray, credential: Credential, by: Derived, key: SecretKey): Slot {
        val iv = random(IV_BYTES)
        return Slot(credential, by.rounds, by.salt,
            iv + gcm(Cipher.ENCRYPT_MODE, by.key, iv, bound(id, credential, by.rounds, by.salt), key.encoded))
    }

    /** null = this secret does not open this slot. */
    fun unwrap(id: ByteArray, slot: Slot, secret: CharArray): SecretKey? = unwrap(id, slot, derive(slot, secret))

    fun unwrap(id: ByteArray, slot: Slot, derived: SecretKey): SecretKey? {
        val iv = slot.wrapped.copyOf(IV_BYTES)
        val sealed = slot.wrapped.copyOfRange(IV_BYTES, slot.wrapped.size)
        return try {
            val owner = bound(id, slot.credential, slot.iterations, slot.salt)
            SecretKeySpec(gcm(Cipher.DECRYPT_MODE, derived, iv, owner, sealed), "AES")
        } catch (_: AEADBadTagException) { null }
    }
}
