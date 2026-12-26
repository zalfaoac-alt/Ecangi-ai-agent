package org.ecangi.agent.cleanv2

/** CHT-04, 08, 09, 10, 18: a new name, a pin, the archive or a project is shown only after it is really on the phone. */
internal object HistoryEdit {
    /**
     * The list to show after [edit] of one chat was written, or null when it was not and nothing may change on the
     * screen. [write] gets the change of the chats on the phone, so newer messages of any chat are never overwritten.
     */
    fun apply(
        shown: List<ChatSession>, id: String, edit: (ChatSession) -> ChatSession,
        write: ((List<ChatSession>) -> List<ChatSession>) -> Unit
    ): List<ChatSession>? {
        var kept: ChatSession? = null
        val wrote = runCatching {
            write { saved -> saved.map { if (it.id == id) edit(it).also { done -> kept = done } else it } }
        }.isSuccess
        val now = kept?.takeIf { wrote } ?: return null
        // What the phone holds is shown, never the change worked out a second time on an older copy.
        return shown.map {
            if (it.id != id) it else it.copy(title = now.title, pinned = now.pinned, archived = now.archived,
                project = now.project, trashed = now.trashed, trashRevision = now.trashRevision)
        }
    }
}
