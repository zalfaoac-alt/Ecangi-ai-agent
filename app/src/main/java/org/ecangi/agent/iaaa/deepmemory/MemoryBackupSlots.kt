package org.ecangi.agent.iaaa.deepmemory

import java.io.ByteArrayOutputStream
import java.io.InputStream
import javax.crypto.SecretKey
import org.json.JSONObject

/** Write to the other slot, never the latest authenticated and parseable copy. */
internal object MemoryBackupSlots {
    private const val MAX_BYTES = 32 * 1024 * 1024

    fun names(salt: ByteArray): List<String> {
        require(salt.size == 16) { "invalid backup salt" }
        val namespace = salt.joinToString("") { "%02x".format(it) }
        return listOf("Eagle-memory-$namespace-A.eagle", "Eagle-memory-$namespace-B.eagle")
    }

    fun boundedRead(input: InputStream): ByteArray {
        val bytes = ByteArrayOutputStream()
        val block = ByteArray(8192)
        while (true) {
            val n = input.read(block)
            if (n == -1) return bytes.toByteArray()
            check(n > 0 && bytes.size() <= MAX_BYTES - n) { "backup exceeds the safe read limit" }
            bytes.write(block, 0, n)
        }
    }

    private fun verifiedExport(bytes: ByteArray, key: SecretKey, salt: ByteArray): Pair<Long, ByteArray> {
        val header = MemoryCrypto.backupHeader(bytes)
        require(header.iterations == MemoryCrypto.ITERATIONS && header.salt.contentEquals(salt))
        val plain = MemoryCrypto.openBackupWithKey(key, bytes)
        val root = JSONObject(String(plain, Charsets.UTF_8))
        val version = root.opt("version")
        require(root.opt("format") == "eagle-memory" && (version == 1 || version == 2))
        require((version == 2) == root.has(ExplicitMemoryBackup.FIELD))
        if (version == 2) ExplicitMemoryBackup.decode(root.getJSONObject(ExplicitMemoryBackup.FIELD))
        require(root.optJSONArray("facts") != null && root.optJSONObject("summaries") != null &&
            root.optJSONArray("sessions") != null)
        return root.getLong("exported") to plain
    }

    fun save(key: SecretKey, salt: ByteArray, json: String, read: (String) -> ByteArray?, write: (String, ByteArray) -> Unit): Boolean {
        val plain = json.toByteArray(Charsets.UTF_8)
        require(plain.size <= MAX_BYTES - 64) { "backup exceeds the safe write limit" }
        val sealed = MemoryCrypto.sealBackup(key, salt, plain)
        verifiedExport(sealed, key, salt) // validate before touching the provider
        val slots = names(salt)
        val current = slots.mapNotNull { name ->
            // IO errors are not corruption and must stop the operation.
            val bytes = read(name) ?: return@mapNotNull null
            try { name to verifiedExport(bytes, key, salt).first } catch (_: Exception) { null }
        }.maxByOrNull { it.second }?.first
        val target = slots.first { it != current }
        write(target, sealed)
        val actual = read(target) ?: return false
        return actual.contentEquals(sealed) && try { verifiedExport(actual, key, salt).second.contentEquals(plain) } catch (_: Exception) { false }
    }
}
