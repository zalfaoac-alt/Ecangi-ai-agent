package org.ecangi.agent.iaaa.documents

import java.io.IOException
import java.io.Reader

/** Local scan of a selected tree. IDs and contents are deliberately absent from the result. */
internal object PhoneFolderSearch {
    const val MAX_QUERY = 4096
    private const val PAGE = 25

    /** What the scan needs of the chosen folder. */
    class Tree(val root: String, val children: (String) -> List<Entry>, val open: (Entry) -> Reader)

    data class Entry(val id: String, val name: String, val folder: Boolean, val plainText: Boolean = false)
    data class Result(
        val matches: List<String>, val totalMatches: Int, val filesExamined: Int,
        val filesNotRead: Int, val foldersNotRead: Int, val nextOffset: Int?
    )

    fun find(tree: Tree, query: String, offset: Int, check: () -> Unit = {}): Result {
        val phrase = query.trim()
        require(phrase.length in 1..MAX_QUERY && offset >= 0)
        return Scan(tree, phrase, offset, check).run()
    }

    private class Scan(val tree: Tree, val phrase: String, val offset: Int, val check: () -> Unit) {
        private val pending = ArrayDeque(listOf(Entry(tree.root, "", true) to ""))
        private val visited = mutableSetOf<String>()
        private val page = mutableListOf<String>()
        private var matches = 0
        private var examined = 0
        private var unread = 0
        private var unavailable = 0

        fun run(): Result {
            while (pending.isNotEmpty()) {
                check()
                val (entry, path) = pending.removeFirst()
                if (visited.add(entry.id)) if (entry.folder) folder(entry, path) else file(entry, path)
            }
            val seen = offset.toLong() + page.size
            return Result(page.toList(), matches, examined, unread, unavailable,
                if (seen < matches) seen.toInt() else null)
        }

        private fun folder(entry: Entry, path: String) {
            val rows = readOrNull { tree.children(entry.id) }
            if (rows == null) unavailable++
            rows.orEmpty().sortedWith(compareBy(Entry::name, Entry::id)).asReversed().forEach { child ->
                check()
                if (safeName(child.name)) pending.addFirst(child to "$path/${child.name}".removePrefix("/"))
                else if (child.folder) unavailable++ else unread++
            }
        }

        private fun file(entry: Entry, path: String) {
            examined++
            val named = entry.name.contains(phrase, ignoreCase = true)
            // null: its words could not be looked at
            val hit = if (named) true
                else if (entry.plainText) readOrNull { tree.open(entry).use { contains(it, phrase, check) } } else null
            if (hit == null) unread++
            if (hit == true) {
                if (matches >= offset && page.size < PAGE) page.add(path)
                matches++
            }
        }
    }

    private fun safeName(name: String) = name.isNotBlank() && !name.startsWith(".") && name.none {
        it == '/' || it == '\\' || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
    }

    private inline fun <T> readOrNull(read: () -> T): T? = try { read() }
        catch (_: IOException) { null }
        catch (_: SecurityException) { null }
        catch (_: IllegalArgumentException) { null }

    private fun contains(reader: Reader, phrase: String, check: () -> Unit): Boolean {
        val buffer = CharArray(MAX_QUERY)
        var tail = ""
        while (true) {
            check()
            val n = reader.read(buffer)
            if (n < 0) return false
            val text = tail + String(buffer, 0, n)
            if (text.contains(phrase, ignoreCase = true)) return true
            tail = text.takeLast(phrase.length - 1)
        }
    }
}
