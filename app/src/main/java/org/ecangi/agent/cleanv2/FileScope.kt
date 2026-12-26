package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import kotlin.coroutines.coroutineContext

/**
 * ATT-25: which files a chat may open again. Projects do not mix: a chat inside a project opens the files of that
 * project's chats, and a file that no chat holds. A chat outside projects finds everything he has, as its search does.
 */
internal object FileScope {
    const val REFUSED = "This file belongs to a chat of another project, so it was not opened here. Tell the owner; " +
        "he can attach it to this chat or ask in the chat that has it."

    /** Pure: [project] null or empty = a chat outside projects, or work without a chat. */
    fun permits(sessions: List<ChatSession>, file: String, project: String?): Boolean {
        if (project.isNullOrEmpty()) return true
        val name = file.substringAfterLast('/')
        val holders = sessions.filter { chat -> chat.everyMessage.any { name in it.attachments || name in it.outputs } }
        return holders.isEmpty() || holders.any { ChatProject.same(it.project, project) }
    }

    suspend fun permits(context: Context, file: String): Boolean {
        val project = coroutineContext[ChatProject]?.name
        return project.isNullOrEmpty() || permits(ChatHistoryManager.loadSessions(context), file, project)
    }
}
