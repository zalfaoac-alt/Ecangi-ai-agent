package org.ecangi.agent.security

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure JCE envelope codec for the 32-byte SQLCipher secret.
 * The AES wrapping key is supplied by AndroidKeyStore in production.
 * Unit tests can use an in-memory test key without claiming AndroidKeyStore was tested.
 */
internal object SqlCipherKeyEnvelope {
    private const val NONCE_BYTES = 12
    private const val PASSPHRASE_BYTES = 32
    private const val TAG_BYTES = 16
    private val random = SecureRandom()

    fun seal(secret: ByteArray, wrappingKey: SecretKey): ByteArray {
        require(secret.size == PASSPHRASE_BYTES) { "INVALID_SQLCIPHER_PASSPHRASE_LENGTH" }
        val nonce = ByteArray(NONCE_BYTES)
        random.nextBytes(nonce)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey, GCMParameterSpec(128, nonce))
        return nonce + cipher.doFinal(secret)
    }

    fun open(envelope: ByteArray, wrappingKey: SecretKey): ByteArray {
        require(envelope.size == NONCE_BYTES + PASSPHRASE_BYTES + TAG_BYTES) {
            "CORRUPT_SQLCIPHER_KEY_ENVELOPE"
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey,
            GCMParameterSpec(128, envelope.copyOfRange(0, NONCE_BYTES)))
        val secret = cipher.doFinal(envelope.copyOfRange(NONCE_BYTES, envelope.size))
        check(secret.size == PASSPHRASE_BYTES) { "INVALID_DECRYPTED_PASSPHRASE_LENGTH" }
        return secret
    }
}
