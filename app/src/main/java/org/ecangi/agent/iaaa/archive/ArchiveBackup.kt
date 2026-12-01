package org.ecangi.agent.iaaa.archive

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * Encrypted archive backup under its own passphrase. It does not use the device Keystore key,
 * so a backup can be restored into a new database on the same or another device.
 */
object ArchiveBackup {
    private const val FORMAT = "EAB1"
    private const val ITERATIONS = 210_000
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val MIN_PASSPHRASE = 12
    private val random = SecureRandom()

    /** Plain JSON of the records, each with its SHA-256. */
    fun encode(records: List<ArchiveRecord>): String {
        val arr = JSONArray()
        records.forEach { r ->
            arr.put(JSONObject().put("id", r.id).put("sourceRef", r.sourceRef).put("kind", r.kind)
                .put("recordedAt", r.recordedAt).put("validAt", r.validAt).put("body", r.body)
                .put("supersedes", r.supersedes).put("sha256", r.sha256))
        }
        return JSONObject().put("format", FORMAT).put("count", records.size).put("records", arr).toString()
    }

    /** Refuses the whole backup if any record's hash does not match its body. Nothing is partly restored. */
    fun decode(json: String): List<ArchiveRecord> {
        val root = JSONObject(json)
        require(root.getString("format") == FORMAT) { "not an archive backup" }
        val arr = root.getJSONArray("records")
        require(arr.length() == root.getInt("count")) { "record count mismatch" }
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val r = ArchiveRecord(o.getString("id"), o.getString("sourceRef"), o.getString("kind"),
                o.getLong("recordedAt"), o.getLong("validAt"), o.getString("body"), o.getString("supersedes"))
            require(r.sha256 == o.getString("sha256")) { "hash mismatch for ${r.id}" }
            r
        }
    }

    /** Output: salt | nonce | AES-GCM ciphertext. The GCM tag protects against tampering. */
    fun seal(plain: ByteArray, passphrase: CharArray): ByteArray {
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val nonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyFrom(passphrase, salt), GCMParameterSpec(128, nonce))
        return salt + nonce + cipher.doFinal(plain)
    }

    /** A wrong passphrase or an altered file fails here with an exception; no partial output. */
    fun open(sealed: ByteArray, passphrase: CharArray): ByteArray {
        require(sealed.size > SALT_BYTES + NONCE_BYTES) { "backup too short" }
        val salt = sealed.copyOfRange(0, SALT_BYTES)
        val nonce = sealed.copyOfRange(SALT_BYTES, SALT_BYTES + NONCE_BYTES)
        val body = sealed.copyOfRange(SALT_BYTES + NONCE_BYTES, sealed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keyFrom(passphrase, salt), GCMParameterSpec(128, nonce))
        return cipher.doFinal(body)
    }

    private fun keyFrom(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        require(passphrase.size >= MIN_PASSPHRASE) { "passphrase too short" }
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, 256)
        try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(raw, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
