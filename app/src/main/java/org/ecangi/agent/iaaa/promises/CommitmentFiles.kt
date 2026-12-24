package org.ecangi.agent.iaaa.promises

import java.io.File
import java.io.IOException

/**
 * Reads documents only inside the folders the owner picked, and never inside one he blocked. A file is read once per
 * version, through a private copy that is removed at once; nothing in his folders is changed, moved or sent.
 */
internal class CommitmentFiles(
    private val tree: Tree, private val extract: suspend (File) -> String?, private val cache: File
) {
    /** One file or folder. [id] names it the same way whichever picked folder it is reached from. */
    data class Entry(
        val uri: String, val id: String, val name: String, val folder: Boolean, val modified: Long, val size: Long
    )

    interface Tree {
        /** The picked folder itself, or null when Android no longer allows reading it. */
        fun root(picked: String): Entry?
        fun children(picked: String, folder: Entry): List<Entry>?
        fun copy(entry: Entry, target: File): Boolean
    }

    private class Walk(val files: MutableList<Entry> = mutableListOf(), var whole: Boolean = true)

    suspend fun read(state: CommitmentState, now: Long): CommitmentPorts.Texts {
        val settings = state.settings
        val roots = settings.allowedFolders.associateWith(tree::root)
        val blocked = settings.blockedFolders.mapNotNullTo(hashSetOf()) { tree.root(it)?.id }
        // A blocked folder that can no longer be recognised could be read by mistake, so nothing is read.
        val sure = blocked.size == settings.blockedFolders.size
        val walk = Walk(whole = roots.values.all { it != null })
        if (sure) roots.forEach { (picked, root) -> if (root != null) list(picked, root, blocked, walk) }
        val changed = walk.files.distinctBy { it.id }.filter { state.files[key(it)] != stamp(it) }
        val taken = changed.sortedByDescending { it.modified }.take(FILES_PER_ROUND)
        val threads = taken.mapNotNull { text(it) }
        val done = state.files + taken.associate { key(it) to stamp(it) }
        val outcome = when {
            settings.allowedFolders.isEmpty() -> SourceOutcome.OFF
            !sure || roots.values.all { it == null } -> SourceOutcome.UNAVAILABLE
            !walk.whole || changed.size > taken.size || threads.size < taken.size -> SourceOutcome.PARTIAL
            else -> SourceOutcome.OK
        }
        return CommitmentPorts.Texts(threads, SourceReport(outcome, now, threads.size), state.copy(files = done))
    }

    private fun list(picked: String, root: Entry, blocked: Set<String>, walk: Walk) {
        val queue = ArrayDeque(listOf(root to 0))
        while (queue.isNotEmpty() && walk.files.size < MOST_FILES) {
            val (folder, depth) = queue.removeFirst()
            val inside = if (folder.id in blocked) emptyList() else tree.children(picked, folder)
            if (inside == null) walk.whole = false
            inside.orEmpty().filter { it.id !in blocked }.forEach { entry ->
                if (!entry.folder) entry.takeIf(::readable)?.let(walk.files::add)
                else if (depth < DEEPEST) queue += entry to depth + 1
                else walk.whole = false
            }
        }
        if (queue.isNotEmpty()) walk.whole = false
    }

    private fun readable(entry: Entry): Boolean =
        entry.name.substringAfterLast('.', "").lowercase() in kinds && entry.size in 1..LARGEST

    private suspend fun text(entry: Entry): SourceThread? {
        cache.mkdirs()
        val copy = File(cache, "commitment-" + key(entry).take(NAME_LENGTH) + "." + entry.name.substringAfterLast('.'))
        val body = try {
            if (tree.copy(entry, copy)) extract(copy) else null
        } catch (_: IOException) {
            null
        } finally {
            copy.delete()
        }
        return body?.takeIf(String::isNotBlank)?.let { whole ->
            SourceThread(CommitmentChannel.FILE, key(entry), ACCOUNT, entry.name, entry.uri,
                CommitmentReply.plain(whole).chunked(PASSAGE).take(PASSAGES).mapIndexed { index, part ->
                    SourceText("passage-${index + 1}", entry.modified, null, part)
                })
        }
    }

    companion object {
        val ACCOUNT: String = CommitmentReader.digest("eagle:files")
        private val kinds = setOf("txt", "md", "csv", "html", "pdf", "docx", "xlsx", "pptx")
        private const val FILES_PER_ROUND = 4
        private const val MOST_FILES = 1500
        private const val DEEPEST = 6
        private const val LARGEST = 15_000_000L
        private const val PASSAGE = 4000
        private const val PASSAGES = 6
        private const val NAME_LENGTH = 16

        private fun key(entry: Entry): String = CommitmentReader.digest(entry.id)
        private fun stamp(entry: Entry): String = "${entry.modified}:${entry.size}"
    }
}
