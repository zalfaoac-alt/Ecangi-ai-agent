package org.ecangi.agent.iaaa.promises

/** Tells whether a folder he picked lies in one he blocked, whatever way he reached it. */
internal class CommitmentFolders(private val tree: CommitmentFiles.Tree) {
    /** Null when it cannot be told; the folder is then not read. */
    fun covers(blocked: Map<String, CommitmentFiles.Entry?>, root: CommitmentFiles.Entry): Boolean? {
        val answers = blocked.map { (picked, outer) -> outer?.let { covers(picked, it, root) } }
        return if (true in answers) true else if (null in answers) null else false
    }

    private fun covers(picked: String, outer: CommitmentFiles.Entry, root: CommitmentFiles.Entry): Boolean? =
        when (if (outer.id == root.id) CommitmentFiles.Holding.YES else tree.holds(outer, root)) {
            CommitmentFiles.Holding.YES -> true
            CommitmentFiles.Holding.NO -> false
            CommitmentFiles.Holding.UNKNOWN -> null
            CommitmentFiles.Holding.LOOK -> look(picked, outer, root.id)
        }

    /** Walks through the blocked folder for its folders only; no file in it is opened. */
    private fun look(picked: String, outer: CommitmentFiles.Entry, wanted: String): Boolean? {
        val queue = ArrayDeque(listOf(outer))
        val seen = hashSetOf(outer.id)
        var whole = true
        while (queue.isNotEmpty() && seen.size < MOST_FOLDERS) {
            val inside = tree.children(picked, queue.removeFirst())
            if (inside == null) whole = false
            queue += inside.orEmpty().filter { it.folder && seen.add(it.id) }
            if (wanted in seen) return true
        }
        return if (whole && queue.isEmpty()) false else null
    }

    companion object {
        private const val MOST_FOLDERS = 2000
        private const val STORAGE = "com.android.externalstorage.documents"
        private const val HOME = "home:"

        /** Android's own views of the phone's storage: one folder can be reached through more than one of them. */
        private val phone = setOf(STORAGE, "com.android.providers.downloads.documents",
            "com.android.providers.media.documents")

        /** For ids of the form "provider:document", as [PickedFolders] gives them. */
        fun holds(outer: String, inner: String): CommitmentFiles.Holding {
            val provider = outer.substringBefore(':')
            val other = inner.substringBefore(':')
            return when {
                provider == other && provider == STORAGE ->
                    if (path(inner).startsWith(path(outer), ignoreCase = true)) CommitmentFiles.Holding.YES
                    else CommitmentFiles.Holding.NO
                provider == other -> CommitmentFiles.Holding.LOOK
                provider in phone && other in phone -> CommitmentFiles.Holding.UNKNOWN
                else -> CommitmentFiles.Holding.NO
            }
        }

        /** The storage and the path in it, closed with "/"; "home" is Android's other name for Documents. */
        private fun path(id: String): String {
            val document = id.substringAfter(':')
            val real = if (document.startsWith(HOME)) "primary:Documents/" + document.removePrefix(HOME) else document
            val inside = real.substringAfter(':').trim('/')
            return real.substringBefore(':') + ":/" + if (inside.isEmpty()) "" else "$inside/"
        }
    }
}
