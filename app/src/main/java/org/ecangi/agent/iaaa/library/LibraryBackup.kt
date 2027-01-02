package org.ecangi.agent.iaaa.library

import javax.crypto.Mac
import javax.crypto.SecretKey
import org.ecangi.agent.iaaa.StrictJson
import org.ecangi.agent.iaaa.deepmemory.BackupEnvelope
import org.ecangi.agent.iaaa.deepmemory.MemoryBackupSlots
import org.ecangi.agent.iaaa.deepmemory.RecoveryKeyring
import org.json.JSONArray
import org.json.JSONObject

private const val FORMAT = "eagle-library"

/**
 * The library's own backup: many files of a moderate size instead of one, so it can grow without an end. Each research
 * stays in its part; a part is written again only when something in it changed. They open with the same credentials as
 * the backup of the memory. A part is written under a new name, read back and compared, and only then the older one of
 * it goes: an interrupted run loses nothing. Last comes the list of the parts that belong together, so a copy that
 * lacks one of them is never taken for a whole one.
 */
internal object LibraryBackup {
    private const val PREFIX = "Eagle-library-"
    private const val PART_CHARS = 4_000_000L
    private const val MARK = 8
    /** The number of the list of parts; the parts themselves begin at one. */
    private const val LIST = 0

    /** What one run did in one place. [whole]: everything that should be there is there and opens. */
    data class Written(val parts: Int, val renewed: Int, val whole: Boolean)

    /** What came out of a place. [damaged]: files that do not open although they belong to this credential. */
    data class Read(val items: List<Pair<LibraryItem, List<LibraryPage>>>, val files: Int, val damaged: Int,
        val foreign: Int,
        /** No list of parts is there whose files are all there too: something is missing. */
        val partial: Boolean = false)

    /** What a restore changed. */
    data class Restored(val added: Int, val known: Int, val damaged: Int, val partial: Boolean = false)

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
        /** True when it is there and opens, written now only when it was not. */
        fun bring(number: Int, plain: ByteArray): Boolean {
            val name = name(ring, number, plain)
            wanted += name
            if (name in there && opens(ring.key, place.read(name), plain)) return true
            if (number != LIST) renewed++
            return MemoryBackupSlots.put(place, name, BackupEnvelope.seal(ring.key, ring.header, plain)) &&
                opens(ring.key, place.read(name), plain)
        }
        parts.forEach { (number, rows) -> if (!bring(number, plain(library, number, rows))) whole = false }
        if (whole) whole = bring(LIST, JSONObject().put("format", FORMAT).put("version", 1).put("part", LIST)
            .put("parts", JSONArray(wanted.sorted())).toString().toByteArray(Charsets.UTF_8))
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
        val lists = ArrayList<List<String>>()
        names.forEach { name ->
            val bytes = place.read(name)
            val header = bytes?.let { runCatching { BackupEnvelope.header(it) }.getOrNull() }
            if (bytes == null || header == null) { damaged++; return@forEach }
            val id = MemoryBackupSlots.namespace(header.id)
            // The slow step is taken once for each credential, not once for each file.
            val key = keys.getOrPut(id) { key(secret, header) }
            if (key == null) { foreign++; return@forEach }
            val found = runCatching {
                val root = root(BackupEnvelope.openWithKey(key, bytes))
                if (root.getInt("part") == LIST) emptyList<Pair<LibraryItem, List<LibraryPage>>>()
                    .also { lists += listed(root) } else items(root)
            }.getOrNull()
            if (found == null) { damaged++; return@forEach }
            found.forEach { one -> if ((items[one.first.id]?.first?.at ?: -1) < one.first.at) items[one.first.id] =
                one }
        }
        return Read(items.values.toList(), names.size, damaged, foreign, names.size > foreign &&
            lists.none(names::containsAll))
    }

    /** Adds what is missing. What is already here stays as it is, and so does what he threw away here. */
    fun restore(library: ResearchLibrary, read: Read): Restored {
        val here = (library.all() + library.all(trash = true)).mapTo(HashSet()) { it.id }
        val missing = read.items.filter { it.first.id !in here }
        missing.forEach { (item, pages) -> library.keep(item, pages) }
        return Restored(missing.size, read.items.size - missing.size, read.damaged, read.partial)
    }

    /** How many of the researches here came out of [read] word for word, pages included. */
    fun proven(library: ResearchLibrary, read: Read): Int {
        val out = read.items.associateBy { it.first.id }
        return library.all().count { row -> out[row.id]?.let { it.first == library.item(row.id) &&
            it.second == library.pages(row.id) } == true }
    }

    private fun key(secret: CharArray, header: BackupEnvelope.Header): SecretKey? = BackupEnvelope.key(secret, header)

    private fun plain(library: ResearchLibrary, number: Int, rows: List<LibraryRow>): ByteArray {
        val items = JSONArray(rows.sortedBy { it.id }.map { row ->
            val (item, pages) = checkNotNull(library.whole(row.id)) { "a research cannot be read" }
            JSONObject().put("item", LibraryCodec.json(item)).put("pages", LibraryCodec.pagesJson(pages))
        })
        return JSONObject().put("format", FORMAT).put("version", 1).put("part", number).put("items", items)
            .toString().toByteArray(Charsets.UTF_8).also { check(MemoryBackupSlots.fits(it.size)) {
                "a part is too large" } }
    }

    private fun opens(key: SecretKey, sealed: ByteArray?, plain: ByteArray): Boolean = sealed != null &&
        runCatching { BackupEnvelope.openWithKey(key, sealed).contentEquals(plain) }.getOrDefault(false)

    /** The mark is made with the backup's key: the name tells a stranger nothing about what is inside. */
    private fun name(ring: RecoveryKeyring.State, number: Int, plain: ByteArray): String {
        val mark = Mac.getInstance("HmacSHA256").apply { init(ring.key) }.doFinal(plain).take(MARK).joinToString("") {
            "%02x".format(it) }
        return library(MemoryBackupSlots.namespace(ring.header.id)) + "-%04d-".format(java.util.Locale.ROOT, number) +
            mark + ".eagle"
    }

    private fun library(namespace: String) = PREFIX + namespace.substringAfterLast('-')
}

private fun root(plain: ByteArray): JSONObject = requireNotNull(
    StrictJson.objectOrNull(String(plain, Charsets.UTF_8)))
    .also { require(it.getString("format") == FORMAT && it.getInt("version") == 1) }

private fun listed(root: JSONObject): List<String> = root.getJSONArray("parts").let {
    all -> (0 until all.length()).map(all::getString) }

private fun items(root: JSONObject): List<Pair<LibraryItem, List<LibraryPage>>> {
    val rows = root.getJSONArray("items")
    return (0 until rows.length()).map { rows.getJSONObject(it) }
        .map { LibraryCodec.item(it.getJSONObject("item")) to LibraryCodec.pages(it.getJSONArray("pages")) }
}
