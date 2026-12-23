package org.ecangi.agent.iaaa.deepmemory

import java.io.ByteArrayOutputStream
import java.io.InputStream
import javax.crypto.SecretKey
import org.json.JSONObject

/** Write to the other slot, never the latest authenticated and parseable copy. */
internal object MemoryBackupSlots {
    const val MAX_BYTES = 32 * 1024 * 1024
    private const val SEALING_ROOM = 1024

    /** One place where backups are kept: a folder, a pair of cloud documents or Eagle's own storage. */
    interface Place {
        fun names(): Set<String>
        /** null = not there. An I/O error is thrown, never reported as "not there". */
        fun read(name: String): ByteArray?
        fun write(name: String, bytes: ByteArray)
        fun delete(name: String)
        /** Whether dated copies may be added beside the two alternating ones. */
        val keepsDays: Boolean
    }

    fun namespace(id: ByteArray): String {
        require(id.size == BackupEnvelope.ID_BYTES) { "invalid backup id" }
        return "Eagle-memory-" + id.joinToString("") { "%02x".format(it) }
    }

    fun names(id: ByteArray): List<String> = listOf("${namespace(id)}-A.eagle", "${namespace(id)}-B.eagle")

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

    private fun verifiedExport(bytes: ByteArray, key: SecretKey, id: ByteArray): Pair<Long, ByteArray> {
        require(BackupEnvelope.header(bytes).id.contentEquals(id))
        val plain = BackupEnvelope.openWithKey(key, bytes)
        val root = JSONObject(String(plain, Charsets.UTF_8))
        val version = root.opt("version")
        require(root.opt("format") == "eagle-memory" && (version == 1 || version == 2))
        require((version == 2) == root.has(ExplicitMemoryBackup.FIELD))
        if (version == 2) ExplicitMemoryBackup.decode(root.getJSONObject(ExplicitMemoryBackup.FIELD))
        require(root.optJSONArray("facts") != null && root.optJSONObject("summaries") != null &&
            root.optJSONArray("sessions") != null)
        return root.getLong("exported") to plain
    }

    /** Seals and checks [json] before any place is touched. */
    fun sealed(key: SecretKey, header: BackupEnvelope.Header, json: String): ByteArray {
        val plain = json.toByteArray(Charsets.UTF_8)
        require(fits(plain.size)) { "backup exceeds the safe write limit" }
        return BackupEnvelope.seal(key, header, plain).also { verifiedExport(it, key, header.id) }
    }

    fun fits(bytes: Int) = bytes <= MAX_BYTES - SEALING_ROOM

    /** true = the copy was read back from [place] and is exactly what was sealed. */
    fun save(key: SecretKey, header: BackupEnvelope.Header, sealed: ByteArray, place: Place): Boolean {
        val slots = names(header.id)
        val current = slots.mapNotNull { name ->
            // IO errors are not corruption and must stop the operation.
            val bytes = place.read(name) ?: return@mapNotNull null
            try { name to verifiedExport(bytes, key, header.id).first } catch (_: Exception) { null }
        }.maxByOrNull { it.second }?.first
        return put(place, slots.first { it != current }, sealed)
    }

    /** Writes and reads back; true = exactly these bytes are there. */
    fun put(place: Place, name: String, sealed: ByteArray): Boolean {
        place.write(name, sealed)
        return place.read(name)?.contentEquals(sealed) == true
    }
}
