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
        /**
         * Backup ids that a credential of his opens although it does not open the new ones. The last copy of them
         * here is spared until he typed or replaced that credential.
         */
        val held: Set<String> get() = emptySet()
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
        // The restore's own reader: a record that could not come back is found now, not on the day it is needed.
        MemoryRestoreInput.parse(json)
        return BackupEnvelope.seal(key, header, plain).also { verifiedExport(it, key, header.id) }
    }

    fun fits(bytes: Int) = bytes <= MAX_BYTES - SEALING_ROOM

    /** What stands in one of the two files, the better the higher [trust]. */
    class Standing(val name: String, val of: String, val trust: Int, val sequence: Long, val exported: Long)

    const val PROVEN = 2
    private const val UNKNOWN = 1
    private const val BROKEN = 0

    /** [keys]: every backup key this phone knows. A file under a key it never had cannot be judged, only spared. */
    fun standing(name: String, bytes: ByteArray, keys: Map<String, SecretKey>): Standing? {
        val header = runCatching { BackupEnvelope.header(bytes) }.getOrNull() ?: return null
        val key = keys[namespace(header.id)]
        val exported = key?.let { runCatching { verifiedExport(bytes, it, header.id).first }.getOrNull() }
        val trust = if (key == null) UNKNOWN else if (exported == null) BROKEN else PROVEN
        return Standing(name, namespace(header.id), trust, header.sequence, exported ?: 0)
    }

    /**
     * true = the copy was read back from [place] and is exactly what was sealed. It never goes over the last good one:
     * a proven file is spared before one that cannot be judged, and that before a broken one. Of two equals the later
     * write is spared, told by its number and not by the clock. [earlier]: backup keys before a credential was
     * replaced; two cloud documents still hold copies under them.
     */
    fun save(key: SecretKey, header: BackupEnvelope.Header, sealed: ByteArray, place: Place,
             earlier: Map<String, SecretKey> = emptyMap()): Boolean {
        val keys = earlier + (namespace(header.id) to key)
        val slots = names(header.id)
        // IO errors are not corruption and must stop the operation.
        val stored = slots.map { place.read(it) }
        val found = slots.zip(stored).mapNotNull { (name, bytes) -> bytes?.let { standing(name, it, keys) } }
        check(!sameFile(stored, found.size)) { "both names lead to one file" }
        val older = found.filter { it.trust == PROVEN && it.of in place.held }.singleOrNull()
        // Two files cannot hold that copy, the last good new one and one being written. Nothing is risked: this place
        // is reported as failing until he settles that credential.
        check(older == null || found.none { it !== older && it.trust == PROVEN }) { "no file is free for a new copy" }
        val spared = older ?: found.maxWithOrNull(compareBy({ it.trust }, { it.sequence }, { it.exported }))
        val next = (found.maxOfOrNull { it.sequence } ?: 0) + 1
        val target = slots.first { it != spared?.name }
        val done = put(place, target, BackupEnvelope.numbered(key, sealed, next))
        // Only the first copy can still hide that a provider gave one file under two names; later ones are seen above.
        return done && (found.isNotEmpty() || !sameFile(slots.map { place.read(it) }, slots.size))
    }

    /** No two copies are alike (own number, own seal): equal ones are one file, which has nothing to spare. */
    private fun sameFile(stored: List<ByteArray?>, copies: Int): Boolean =
        copies == stored.size && stored.drop(1).all { it != null && it.contentEquals(stored.first()) }

    /** Writes and reads back; true = exactly these bytes are there. */
    fun put(place: Place, name: String, sealed: ByteArray): Boolean {
        place.write(name, sealed)
        return place.read(name)?.contentEquals(sealed) == true
    }
}
