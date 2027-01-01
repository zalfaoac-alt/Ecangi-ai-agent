package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.IOException

/**
 * Reads documents only inside the folders the owner picked, and never inside one he blocked. A file is read once per
 * version, through a private copy that is removed at once; nothing in his folders is changed, moved or sent.
 */
internal class CommitmentFiles(
    private val tree: Tree, private val extract: suspend (File) -> String?, private val cache: File,
    private val granted: () -> Boolean = { true }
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

        /** Whether [inner] is [outer] or lies in it, as far as the names of the two tell. */
        fun holds(outer: Entry, inner: Entry): Holding = Holding.LOOK
    }

    /** [LOOK]: the names do not tell, but walking through the outer folder does. [UNKNOWN]: nothing here can. */
    enum class Holding { YES, NO, LOOK, UNKNOWN }

    /** What was read of one file now. Null when it could not be read; no thread when there is nothing in it. */
    private class Part(val thread: SourceThread?, val next: Int?)

    private class Walk(val files: MutableList<Entry> = mutableListOf(), var whole: Boolean = true)

    suspend fun read(state: CommitmentState, now: Long): CommitmentPorts.Texts {
        val settings = state.settings
        val roots = settings.allowedFolders.associateWith(tree::root)
        val blocked = settings.blockedFolders.associateWith(tree::root)
        // A blocked folder that can no longer be recognised could be read by mistake, so nothing is read.
        val sure = blocked.values.all { it != null }
        val walk = Walk(whole = roots.values.all { it != null })
        if (sure) roots.forEach { (picked, root) -> if (root != null) enter(picked, root, blocked, walk) }
        val open = walk.files.distinctBy { it.id }.map { FileProgress.of(state.files[key(it)], it) }
            .filterNot { it.finished }
        val read = turn(open, now).mapNotNull { if (granted()) it to text(it.entry, it.reached) else null }
        val after = read.map { (file, part) -> later(file, part, now) }
        val all = open.size == read.size && read.indices.all { after[it].finished && threaded(read[it]) }
        val outcome = when {
            settings.allowedFolders.isEmpty() -> SourceOutcome.OFF
            !sure || roots.values.all { it == null } -> SourceOutcome.UNAVAILABLE
            walk.whole && all -> SourceOutcome.OK
            else -> SourceOutcome.PARTIAL
        }
        val threads = read.mapNotNull { it.second?.thread }
        val given = read.indices.count { after[it].finished && !threaded(read[it]) }
        return CommitmentPorts.Texts(threads, SourceReport(outcome, now, threads.size),
            state.copy(files = state.files + after.associate { key(it.entry) to it.text }), given)
    }

    private fun later(file: FileProgress, part: Part?, now: Long): FileProgress =
        if (part == null) file.failed(now) else file.read(part.next)

    private fun threaded(read: Pair<FileProgress, Part?>): Boolean = read.second?.thread != null

    /** A folder he blocked keeps everything in it closed, also a part of it that he picked by itself. */
    private fun enter(picked: String, root: Entry, blocked: Map<String, Entry?>, walk: Walk) {
        when (CommitmentFolders(tree).covers(blocked, root)) {
            true -> Unit
            null -> walk.whole = false
            false -> list(picked, root, blocked.values.mapNotNullTo(hashSetOf()) { it?.id }, walk)
        }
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

    /** What this round reads: new files first, then those that failed before and are due again. */
    private fun turn(open: List<FileProgress>, now: Long) = open.filter { it.due(now) }
        .sortedWith(compareBy<FileProgress> { it.failures }.thenByDescending { it.entry.modified })
        .take(FILES_PER_ROUND)

    private fun readable(entry: Entry): Boolean =
        entry.name.substringAfterLast('.', "").lowercase() in kinds && entry.size in 1..LARGEST

    private suspend fun text(entry: Entry, from: Int): Part? {
        cache.mkdirs()
        val copy = File(cache, "commitment-" + key(entry).take(NAME_LENGTH) + "." + entry.name.substringAfterLast('.'))
        val body = try {
            if (tree.copy(entry, copy)) extract(copy) else null
        } catch (stop: CancellationException) {
            throw stop
        } catch (_: IOException) {
            null
        } catch (_: IllegalStateException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IndexOutOfBoundsException) {
            null
        } finally {
            copy.delete()
        }
        return body?.let { whole ->
            if (whole.isBlank()) return Part(null, null)
            val passages = passages(CommitmentReply.plain(whole))
            val now = passages.drop(from).take(PASSAGES).mapIndexed { index, part ->
                SourceText("passage-${from + index + 1}", entry.modified, null, part)
            }
            Part(SourceThread(CommitmentChannel.FILE, key(entry), ACCOUNT, entry.name, entry.uri, now),
                (from + PASSAGES).takeIf { it < passages.size })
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
        // As long as the longest quote, so a sentence cut by one passage is whole in the next.
        private const val SHARED = CommitmentReply.QUOTE_LIMIT
        private const val PASSAGES = 6
        private const val NAME_LENGTH = 16

        /** The whole text in pieces that share their edges. */
        fun passages(text: String): List<String> = generateSequence(0) { it + PASSAGE - SHARED }
            .takeWhile { it == 0 || it + SHARED < text.length }
            .map { text.substring(it, minOf(it + PASSAGE, text.length)) }.toList()

        private fun key(entry: Entry): String = CommitmentReader.digest(entry.id)
    }
}
