package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Which project the chat being answered belongs to. Projects do not mix: a chat inside a project is reminded only of
 * that project's chats, and a chat outside projects is not reminded of theirs unless Eagle looks them up for him.
 * [name] empty = a chat outside projects; null = every chat (he asked across projects). No element = no chat at all
 * (background work), which sees every chat as before.
 */
class ChatProject(val name: String?) : AbstractCoroutineContextElement(ChatProject) {
    companion object Key : CoroutineContext.Key<ChatProject> {
        /** What is brought into a chat by itself. */
        fun reminded(sessions: List<ChatSession>, project: String?): List<ChatSession> =
            if (project == null) sessions else sessions.filter { it.project == project }

        /** What a search he asked for reaches: from a chat outside projects, everything. */
        fun searched(sessions: List<ChatSession>, project: String?): List<ChatSession> =
            if (project.isNullOrEmpty()) sessions else reminded(sessions, project)

        /** The same project, however the spaces and letters were typed. */
        fun same(name: String, project: String): Boolean = clean(name).equals(clean(project), ignoreCase = true)

        private fun clean(name: String) = name.replace(Regex("\\s+"), " ").trim()

        /** Found in a project's chat: the row says which, so projects are never confused in an answer. */
        fun labelled(row: String, project: String): String = if (project.isBlank()) row else "[project: $project] $row"
    }
}
