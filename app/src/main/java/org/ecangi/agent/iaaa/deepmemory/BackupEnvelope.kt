package org.ecangi.agent.iaaa.deepmemory

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey

/**
 * Backup format "EGB2" (envelope encryption, the way LUKS and age do it). The content is sealed once with a random
 * 256-bit key (AES-256-GCM). That key is wrapped separately under every credential, so any one of them opens the file
 * and one can be replaced without the others. The whole header is authenticated with the content; it ends with
 * the number of the write, so the newer of two copies is known even when the phone's clock was wrong.
 */
internal object BackupEnvelope {
    private val MAGIC = "EGB2".toByteArray(Charsets.US_ASCII)
    const val ID_BYTES = 16
    private const val SLOT_BYTES = 1 + Int.SIZE_BYTES + KeyWrap.SALT_BYTES + KeyWrap.WRAPPED_BYTES
    private const val PREFIX_BYTES = 4 + ID_BYTES + 1
    class Header(val id: ByteArray, val slots: List<KeyWrap.Slot>, val sequence: Long = 0) {
        init {
            require(id.size == ID_BYTES && slots.isNotEmpty()) { "damaged backup header" }
            require(slots.map { it.credential }.toSet().size == slots.size) { "damaged backup header" }
        }
    }
    class Opened(val key: SecretKey, val header: Header, val credential: Credential, val plain: ByteArray,
                 /** The proven credential after PBKDF2. */
                 val derived: SecretKey)

    fun isEnvelope(b: ByteArray) = b.size > PREFIX_BYTES + SLOT_BYTES && b.copyOf(MAGIC.size).contentEquals(MAGIC)

    private fun bytes(h: Header): ByteArray = ByteArrayOutputStream().apply {
        write(MAGIC); write(h.id); write(h.slots.size)
        h.slots.forEach { s ->
            write(s.credential.code)
            write(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(s.iterations).array()); write(s.salt); write(s.wrapped)
        }
        write(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(h.sequence).array())
    }.toByteArray()

    fun seal(key: SecretKey, header: Header, plain: ByteArray): ByteArray =
        close(key, header, ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(plain) } }
            .toByteArray())

    /** The same content as the write number [sequence]; opened again before it is handed out. */
    fun numbered(key: SecretKey, data: ByteArray, sequence: Long): ByteArray {
        val packed = packed(key, data)
        val header = header(data)
        return close(key, Header(header.id, header.slots, sequence), packed)
            .also { check(packed(key, it).contentEquals(packed)) { "the numbered copy differs" } }
    }

    private fun close(key: SecretKey, header: Header, packed: ByteArray): ByteArray {
        val head = bytes(header)
        val iv = KeyWrap.random(KeyWrap.IV_BYTES)
        return head + iv + KeyWrap.gcm(Cipher.ENCRYPT_MODE, key, iv, head, packed)
    }

    fun header(data: ByteArray): Header {
        require(isEnvelope(data)) { "not an Eagle backup" }
        val from = ByteBuffer.wrap(data, MAGIC.size, data.size - MAGIC.size)
        fun take(n: Int) = ByteArray(n).also { from.get(it) }
        val id = take(ID_BYTES)
        val count = from.get().toInt()
        require(count in 1..Credential.entries.size) { "damaged backup header" }
        val least = PREFIX_BYTES + count * SLOT_BYTES + Long.SIZE_BYTES + KeyWrap.IV_BYTES + KeyWrap.TAG_BYTES
        require(data.size > least) { "damaged backup header" }
        val slots = List(count) {
            val code = from.get().toInt()
            val credential = requireNotNull(Credential.entries.firstOrNull { it.code == code }) { "unknown credential" }
            val rounds = from.getInt()
            require(rounds in KeyWrap.allowedRounds) { "damaged backup header" }
            KeyWrap.Slot(credential, rounds, take(KeyWrap.SALT_BYTES), take(KeyWrap.WRAPPED_BYTES))
        }
        return Header(id, slots, from.getLong())
    }

    /** The content, or an error that says the file (not the secret) is damaged. */
    fun openWithKey(key: SecretKey, data: ByteArray): ByteArray =
        GZIPInputStream(ByteArrayInputStream(packed(key, data))).use(MemoryBackupSlots::boundedRead)

    private fun packed(key: SecretKey, data: ByteArray): ByteArray {
        val head = bytes(header(data))
        val iv = data.copyOfRange(head.size, head.size + KeyWrap.IV_BYTES)
        return try {
            KeyWrap.gcm(Cipher.DECRYPT_MODE, key, iv, head, data.copyOfRange(head.size + KeyWrap.IV_BYTES, data.size))
        } catch (_: AEADBadTagException) { throw IllegalArgumentException("damaged backup content") }
    }

    /** Tries [secret] as what it looks like: a whole recovery code against the codes, anything as the passphrase. */
    fun open(secret: CharArray, data: ByteArray): Opened {
        val header = header(data)
        val (slot, derived, key) = unlock(secret, header)
            ?: throw IllegalArgumentException("wrong passphrase or damaged backup", AEADBadTagException())
        return Opened(key, header, slot.credential, openWithKey(key, data), derived)
    }

    /** The key of every file with this header, or null when [secret] is none of its credentials. */
    fun key(secret: CharArray, header: Header): SecretKey? = unlock(secret, header)?.third

    private fun unlock(secret: CharArray, header: Header): Triple<KeyWrap.Slot, SecretKey, SecretKey>? {
        val code = RecoveryCode.normalize(secret)
        return header.slots.firstNotNullOfOrNull { slot ->
            val derived = (if (slot.credential.written) code else secret)?.let { KeyWrap.derive(slot, it) }
            derived?.let { KeyWrap.unwrap(header.id, slot, it) }?.let { Triple(slot, derived, it) }
        }
    }
}
