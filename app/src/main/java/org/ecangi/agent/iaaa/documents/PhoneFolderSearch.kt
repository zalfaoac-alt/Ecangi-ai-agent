package org.ecangi.agent.iaaa.documents

import java.io.IOException
import java.io.Reader

/** Local scan of a selected tree. IDs and contents are deliberately absent from the result. */
internal object PhoneFolderSearch {
    data class Entry(val id: String, val name: String, val folder: Boolean, val plainText: Boolean = false)
    data class Result(
        val matches: List<String>, val totalMatches: Int, val filesExamined: Int,
        val filesNotRead: Int, val foldersNotRead: Int, val nextOffset: Int?
    )

    fun find(
        root: String, query: String, offset: Int, children: (String) -> List<Entry>,
        open: (Entry) -> Reader, check: () -> Unit = {}
    ): Result {
        val phrase = query.trim()
        require(phrase.isNotEmpty() && phrase.length <= 4096 && offset >= 0)
        val pending = ArrayDeque<Pair<Entry, String>>()
        pending.add(Entry(root, "", true) to "")
        val visited = mutableSetOf<String>()
        val page = mutableListOf<String>()
        var matches = 0
        var examined = 0
        var unread = 0
        var unavailable = 0
        while (pending.isNotEmpty()) {
            check()
            val (entry, path) = pending.removeFirst()
            if (!visited.add(entry.id)) continue
            if (entry.folder) {
                val rows = readOrNull { children(entry.id) }
                if (rows == null) unavailable++
                else rows.sortedWith(compareBy(Entry::name, Entry::id)).asReversed().forEach { child ->
                    check()
                    if (safeName(child.name)) pending.addFirst(child to if (path.isEmpty()) child.name else "$path/${child.name}")
                    else if (child.folder) unavailable++ else unread++
                }
            } else {
                examined++
                val hit = entry.name.contains(phrase, ignoreCase = true) || if (!entry.plainText) {
                    unread++; false
                } else {
                    readOrNull { open(entry).use { contains(it, phrase, check) } } ?: false.also { unread++ }
                }
                if (hit) {
                    if (matches >= offset && page.size < 25) page.add(path)
                    matches++
                }
            }
        }
        val seen = offset.toLong() + page.size
        return Result(page.toList(), matches, examined, unread, unavailable, if (seen < matches) seen.toInt() else null)
    }

    private fun safeName(name: String) = name.isNotBlank() && !name.startsWith(".") && name.none {
        it == '/' || it == '\\' || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
    }

    private inline fun <T> readOrNull(read: () -> T): T? = try { read() }
        catch (_: IOException) { null }
        catch (_: SecurityException) { null }
        catch (_: IllegalArgumentException) { null }

    private fun contains(reader: Reader, phrase: String, check: () -> Unit): Boolean {
        val buffer = CharArray(4096)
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
