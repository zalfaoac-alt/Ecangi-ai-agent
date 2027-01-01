package org.ecangi.agent.iaaa.library

import android.content.Context
import java.io.File
import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.HybridRetriever
import org.ecangi.agent.iaaa.deepmemory.TextIndex

/**
 * Every research Eagle did, kept as knowledge of its own: the question, the report, the facts with their sources and
 * dates, and the texts of the pages it rests on. Apart from what the owner said himself, so a website's words are
 * never taken for his. One sealed file for each research and one for its pages; the index only says what is there
 * and is built again from them when it is lost. Nothing leaves it without him.
 */
internal class ResearchLibrary(private val dir: File, private val now: () -> Long = System::currentTimeMillis) {
    /** Keeps or renews one research. True only when it is really on the phone's storage. */
    fun keep(item: LibraryItem, pages: List<LibraryPage>): Boolean = synchronized(LOCK) {
        val known = index()
        val earlier = known.firstOrNull { it.id == item.id }
        val body = LibraryCodec.item(item)
        val texts = LibraryCodec.pages(pages)
        SecureJson.write(file(item.id), body)
        if (pages.isEmpty()) check(away(pagesFile(item.id))) { "old pages are still here" } else SecureJson.write(pagesFile(item.id), texts)
        save(known.filterNot { it.id == item.id } + row(item, body.length, if (pages.isEmpty()) 0 else texts.length)
            .copy(usedAt = earlier?.usedAt ?: 0, uses = earlier?.uses ?: 0, part = earlier?.part ?: 0))
        true
    }

    /** Newest first; what lies in the trash only on request. */
    fun all(trash: Boolean = false): List<LibraryRow> = synchronized(LOCK) { index() }
        .filter { (it.trashedAt > 0) == trash }.sortedByDescending { it.at }

    fun item(id: String): LibraryItem? = synchronized(LOCK) { read(file(id))?.let(LibraryCodec::item) }

    fun pages(id: String): List<LibraryPage> =
        synchronized(LOCK) { read(pagesFile(id))?.let(LibraryCodec::pages).orEmpty() }

    /** One research with its pages as they stand at one moment: never the new report beside the old pages. */
    fun whole(id: String): Pair<LibraryItem, List<LibraryPage>>? = synchronized(LOCK) { item(id)?.let { it to pages(id) } }

    /** What he asked before that bears on [query], best first. */
    fun find(query: String, most: Int, project: String? = null): List<LibraryRow> =
        all().filter { project == null || it.project == project }.let { rows ->
        val docs = texts(rows)
        HybridRetriever.joined(listOf(TextIndex.rank(query, docs, docs.size).map { it.first }, HybridRetriever.meant(query, docs)), most).map { rows[it] }
    }

    fun used(id: String) = change(setOf(id)) { it.copy(usedAt = now(), uses = it.uses + 1) }

    fun trash(ids: Set<String>) = change(ids) { it.copy(trashedAt = now()) }

    fun restore(ids: Set<String>) = change(ids) { it.copy(trashedAt = 0) }

    fun part(ids: Set<String>, part: Int) = change(ids) { it.copy(part = part) }

    /** Only the page texts go; the report and its quotes stay, so the knowledge stays. */
    fun dropPages(ids: Set<String>) = synchronized(LOCK) {
        val gone = ids.filter { away(pagesFile(it)) }.toSet()
        change(gone) { it.copy(pageChars = 0) }
    }

    /** For good, and only what already lies in the trash. */
    fun erase(ids: Set<String>): Int = synchronized(LOCK) {
        val rows = index()
        val gone = rows.filter { it.id in ids && it.trashedAt > 0 }
            .filter { row -> listOf(pagesFile(row.id), file(row.id)).all(::away) }
        // Twice: the index keeps its previous version beside it, and that one still named them.
        if (gone.isNotEmpty()) repeat(2) { save(rows - gone.toSet()) }
        gone.size
    }

    /** What was made out of a deleted chat goes with it, wherever it lies. */
    fun forget(chat: String, tasks: Set<String>): Unit = synchronized(LOCK) {
        val gone = index().filter { it.id in tasks || (chat.isNotEmpty() && it.chat == chat) }.mapTo(HashSet()) { it.id }
        if (gone.isEmpty()) return
        trash(gone)
        check(erase(gone) == gone.size) { "a research of a deleted chat is still here" }
    }

    fun empty(): Boolean = synchronized(LOCK) { index().isEmpty() }

    /** What the library takes on the phone. */
    fun bytes(): Long = dir.listFiles().orEmpty().sumOf { it.length() }

    private fun change(ids: Set<String>, edit: (LibraryRow) -> LibraryRow) = synchronized(LOCK) {
        val rows = index()
        if (rows.any { it.id in ids }) save(rows.map { if (it.id in ids) edit(it) else it })
    }

    private fun index(): List<LibraryRow> {
        val file = File(dir, INDEX)
        val saved = try { SecureJson.text(file)?.let(LibraryCodec::rows) } catch (e: SecureJson.Damaged) {
            // Without the phone's key nothing can be said about what is there, and nothing may be written over it.
            if (DeviceKey.onPhone && DeviceKey.get() == null) throw e
            null
        } catch (_: org.json.JSONException) { null }
        return saved ?: rebuilt(file)
    }

    private fun rebuilt(file: File): List<LibraryRow> {
        val files = dir.listFiles().orEmpty().filter { ITEM.matches(it.name) }
        if (files.isEmpty() && !file.exists()) return emptyList()
        if (file.exists()) StorageRecovery.keepOrRefuse(file, "research library index")
        return files.mapNotNull { f ->
            val body = runCatching { read(f) }.getOrNull()
            val item = body?.let { runCatching { LibraryCodec.item(it) }.getOrNull() }
            item?.let { row(it, body.length, pagesFile(it.id).length().toInt()) }
        }.also(::save)
    }

    private fun save(rows: List<LibraryRow>) { dir.mkdirs(); SecureJson.write(File(dir, INDEX), LibraryCodec.rows(rows)) }

    /** A file goes with the earlier version kept beside it, or it would come back from there. */
    private fun away(file: File): Boolean =
        listOf("", ".prev", ".tmp", ".prev.tmp").map { File(file.path + it) }.all { !it.exists() || it.delete() }

    private fun read(file: File): String? = SecureJson.text(file)

    private fun file(id: String) = File(dir, checked(id) + ".json")
    private fun pagesFile(id: String) = File(dir, checked(id) + ".pages.json")
    private fun checked(id: String): String = id.also { require(ID.matches(it)) { "not a library id" } }

    companion object {
        const val FOLDER = "research-library"
        private const val INDEX = "index.json"
        private const val WORDS = 1500
        private val LOCK = Any()
        private val ID = Regex("[A-Za-z0-9-]{1,64}")
        private val ITEM = Regex("(?!index\\.json)[A-Za-z0-9-]{1,64}\\.json")

        /** What is searched of each research; its question counts twice. */
        fun texts(rows: List<LibraryRow>): List<String> = rows.map { it.question + "\n" + it.question + "\n" + it.words }

        fun of(context: Context): ResearchLibrary {
            DeviceKey.init(context)
            return ResearchLibrary(File(context.filesDir, FOLDER))
        }

        internal fun row(item: LibraryItem, chars: Int, pageChars: Int) = LibraryRow(item.id, item.at, item.question,
            item.report.take(WORDS), item.complete, item.project, item.chat, item.personal, chars, pageChars)
    }
}
