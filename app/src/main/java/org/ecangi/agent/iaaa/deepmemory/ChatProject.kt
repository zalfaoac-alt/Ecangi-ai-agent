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
class ChatProject(val name: String?, /** The id of the chat itself. */ val chat: String = "") : AbstractCoroutineContextElement(ChatProject) {
    companion object Key : CoroutineContext.Key<ChatProject> {
        /** What is brought into a chat by itself. */
        fun reminded(sessions: List<ChatSession>, project: String?): List<ChatSession> =
            if (project == null) sessions else sessions.filter { it.project == project }

        /** What a search he asked for reaches: from a chat outside projects, everything. */
        fun searched(sessions: List<ChatSession>, project: String?): List<ChatSession> =
            if (project.isNullOrEmpty()) sessions else reminded(sessions, project)

        /**
         * Facts follow the same rule (CHT-20): in a chat, a fact learned inside a project is only for that project;
         * what
         * is about him (his profile, his home, his work) and what he ordered to remember belong to no project.
         */
        fun knownIn(facts: List<FactStore.Fact>, project: String?): List<FactStore.Fact> =
            if (project == null) facts else facts.filter { it.project.isEmpty() || sameScope(it.project, project) }

        /** The facts a search he asked for reaches: from a chat outside projects, all of them. */
        fun foundIn(facts: List<FactStore.Fact>, project: String?): List<FactStore.Fact> = knownIn(
            facts, project?.ifEmpty { null })

        /** The project a newly learned fact belongs to; empty = to him, wherever he speaks. */
        fun ofFact(kind: FactStore.Kind, slot: String?, project: String?): String =
            if (kind == FactStore.Kind.PROFILE || !slot.isNullOrEmpty()) "" else project.orEmpty()

        /** The actual saved project scope is a label identity, not a fuzzy lookup. */
        fun sameScope(name: String, project: String): Boolean = name == project

        /** A fuzzy lookup can help locate a project, but must not authorize cross-project disclosure. */
        fun same(name: String, project: String): Boolean = clean(name).equals(clean(project), ignoreCase = true)

        private fun clean(name: String) = name.replace(Regex("\\s+"), " ").trim()

        /** Found in a project's chat: the row says which, so projects are never confused in an answer. */
        fun labelled(row: String, project: String): String = if (project.isBlank()) row else "[project: $project] $row"
    }
}
