package org.ecangi.agent.iaaa.library

import javax.crypto.Mac
import javax.crypto.SecretKey
import org.ecangi.agent.iaaa.StrictJson
import org.ecangi.agent.iaaa.deepmemory.BackupEnvelope
import org.ecangi.agent.iaaa.deepmemory.MemoryBackupSlots
import org.ecangi.agent.iaaa.deepmemory.RecoveryKeyring
import org.json.JSONArray
import org.json.JSONObject

/**
 * The library's own backup: many files of a moderate size instead of one, so it can grow without an end. Each research
 * stays in its part; a part is written again only when something in it changed. They open with the same credentials as
 * the backup of the memory. A part is written under a new name, read back and compared, and only then the older one of
 * it goes: an interrupted run loses nothing.
 */
internal object LibraryBackup {
    private const val PREFIX = "Eagle-library-"
    private const val FORMAT = "eagle-library"
    private const val PART_CHARS = 4_000_000L
    private const val MARK = 8

    /** What one run did in one place. [whole]: everything that should be there is there and opens. */
    data class Written(val parts: Int, val renewed: Int, val whole: Boolean)

    /** What came out of a place. [damaged]: files that do not open although they belong to this credential. */
    data class Read(val items: List<Pair<LibraryItem, List<LibraryPage>>>, val files: Int, val damaged: Int, val foreign: Int)

    /** What a restore changed. */
    data class Restored(val added: Int, val known: Int, val damaged: Int)

    /** Gives every new research its part. */
    fun assign(library: ResearchLibrary) {
        val rows = library.all() + library.all(trash = true)
        var part = rows.maxOfOrNull { it.part } ?: 0
        var filled = rows.filter { it.part == part }.sumOf { it.size }
        val now = HashMap<Int, MutableSet<String>>()
        rows.filter { it.part == 0 }.sortedBy { it.at }.forEach { row ->
            if (part == 0 || (filled > 0 && filled + row.size > PART_CHARS)) { part++; filled = 0 }
            filled += row.size
            now.getOrPut(part) { HashSet() } += row.id
        }
        now.forEach { (number, ids) -> library.part(ids, number) }
    }

    /** Brings [place] to what the library holds now. What he put into the trash is not carried further. */
    fun write(library: ResearchLibrary, ring: RecoveryKeyring.State, place: MemoryBackupSlots.Place): Written {
        val parts = library.all().groupBy { it.part }.filterKeys { it > 0 }.toSortedMap()
        val there = place.names()
        var renewed = 0
        val wanted = HashSet<String>()
        var whole = true
        parts.forEach { (number, rows) ->
            val plain = plain(library, number, rows)
            val name = name(ring, number, plain)
            wanted += name
            if (name in there && opens(ring.key, place.read(name), plain)) return@forEach
            renewed++
            if (!MemoryBackupSlots.put(place, name, BackupEnvelope.seal(ring.key, ring.header, plain)) ||
                !opens(ring.key, place.read(name), plain)) whole = false
        }
        // Older files go only when all that replaces them is proven to be there.
        val mine = (ring.earlier.keys - ring.held + MemoryBackupSlots.namespace(ring.header.id)).map(::library)
        if (whole) there.filter { old -> old !in wanted && mine.any(old::startsWith) }.forEach(place::delete)
        return Written(parts.size, renewed, whole)
    }

    /** Opens everything in [place] with one of his credentials, the way a new phone would. */
    fun read(place: MemoryBackupSlots.Place, secret: CharArray): Read {
        val names = place.names().filter { it.startsWith(PREFIX) }.sorted()
        val keys = HashMap<String, SecretKey?>()
        var damaged = 0
        var foreign = 0
        val items = LinkedHashMap<String, Pair<LibraryItem, List<LibraryPage>>>()
        names.forEach { name ->
            val bytes = place.read(name)
            val header = bytes?.let { runCatching { BackupEnvelope.header(it) }.getOrNull() }
            if (bytes == null || header == null) { damaged++; return@forEach }
            val id = MemoryBackupSlots.namespace(header.id)
            // The slow step is taken once for each credential, not once for each file.
            val key = keys.getOrPut(id) { key(secret, header) }
            if (key == null) { foreign++; return@forEach }
            val found = runCatching { items(BackupEnvelope.openWithKey(key, bytes)) }.getOrNull()
            if (found == null) { damaged++; return@forEach }
            found.forEach { one -> if ((items[one.first.id]?.first?.at ?: -1) < one.first.at) items[one.first.id] = one }
        }
        return Read(items.values.toList(), names.size, damaged, foreign)
    }

    /** Adds what is missing. What is already here stays as it is, and so does what he threw away here. */
    fun restore(library: ResearchLibrary, read: Read): Restored {
        val here = (library.all() + library.all(trash = true)).mapTo(HashSet()) { it.id }
        val missing = read.items.filter { it.first.id !in here }
        missing.forEach { (item, pages) -> library.keep(item, pages) }
        return Restored(missing.size, read.items.size - missing.size, read.damaged)
    }

    /** How many of the researches here came out of [read] word for word, pages included. */
    fun proven(library: ResearchLibrary, read: Read): Int {
        val out = read.items.associateBy { it.first.id }
        return library.all().count { row -> out[row.id]?.let { it.first == library.item(row.id) && it.second == library.pages(row.id) } == true }
    }

    private fun key(secret: CharArray, header: BackupEnvelope.Header): SecretKey? = BackupEnvelope.key(secret, header)

    private fun plain(library: ResearchLibrary, number: Int, rows: List<LibraryRow>): ByteArray {
        val items = JSONArray(rows.sortedBy { it.id }.map { row ->
            val item = checkNotNull(library.item(row.id)) { "a research cannot be read" }
            JSONObject().put("item", LibraryCodec.json(item)).put("pages", LibraryCodec.pagesJson(library.pages(row.id)))
        })
        return JSONObject().put("format", FORMAT).put("version", 1).put("part", number).put("items", items)
            .toString().toByteArray(Charsets.UTF_8).also { check(MemoryBackupSlots.fits(it.size)) { "a part is too large" } }
    }

    private fun items(plain: ByteArray): List<Pair<LibraryItem, List<LibraryPage>>> {
        val root = requireNotNull(StrictJson.objectOrNull(String(plain, Charsets.UTF_8)))
        require(root.getString("format") == FORMAT && root.getInt("version") == 1)
        val rows = root.getJSONArray("items")
        return (0 until rows.length()).map { rows.getJSONObject(it) }
            .map { LibraryCodec.item(it.getJSONObject("item")) to LibraryCodec.pages(it.getJSONArray("pages")) }
    }

    private fun opens(key: SecretKey, sealed: ByteArray?, plain: ByteArray): Boolean = sealed != null &&
        runCatching { BackupEnvelope.openWithKey(key, sealed).contentEquals(plain) }.getOrDefault(false)

    /** The mark is made with the backup's key: the name tells a stranger nothing about what is inside. */
    private fun name(ring: RecoveryKeyring.State, number: Int, plain: ByteArray): String {
        val mark = Mac.getInstance("HmacSHA256").apply { init(ring.key) }.doFinal(plain).take(MARK).joinToString("") { "%02x".format(it) }
        return library(MemoryBackupSlots.namespace(ring.header.id)) + "-%04d-".format(java.util.Locale.ROOT, number) + mark + ".eagle"
    }

    private fun library(namespace: String) = PREFIX + namespace.substringAfterLast('-')
}
