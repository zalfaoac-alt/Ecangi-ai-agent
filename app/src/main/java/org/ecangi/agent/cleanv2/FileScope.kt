package org.ecangi.agent.cleanv2

import android.content.Context
import java.io.File
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * ATT-25: which files a chat may open again. A chat opens the files of its own project (a chat outside projects:
 * those of
 * the chats outside projects) and a file that no chat holds. A file of another place opens only on his own word: he
 * wrote its name in this message, or he says yes on the card that names the file and where it belongs.
 */
internal object FileScope {
    const val REFUSED = "This file belongs to a chat of another project and the owner has not agreed to open it here. Tell him; " +
        "he can write the file's full name, attach it to this chat or ask in the chat that has it."

    /** Pure: the project the file belongs to when this chat may not open it by itself; empty = chats outside projects. */
    fun foreign(sessions: List<ChatSession>, file: String, project: String?): String? {
        if (project == null) return null
        val name = leaf(file)
        val authored = file.startsWith("created/") || file.startsWith("agent_outputs/")
        val exact = if (authored) sessions.filter { chat -> chat.everyMessage.any { file in it.outputs } } else emptyList()
        val holders = exact.ifEmpty { sessions.filter { chat -> chat.everyMessage.any { message ->
            (!authored && name in message.attachments) || message.outputs.any {
                if (authored) it == name else leaf(it) == name
            }
        } } }
        return if (holders.isEmpty() || holders.any { ChatProject.sameScope(it.project, project) }) null else holders.first().project
    }

    /** Pure: his message holds the whole file name, with its ending, and not as a part of a longer name, also one of [known]. */
    fun named(message: String, file: String, known: Collection<String> = emptyList()): Boolean {
        val name = leaf(file)
        if (name.isBlank()) return false
        val longer = known.map(::leaf).filter { it.length > name.length && it.contains(name, ignoreCase = true) }
            .flatMap { places(message, it) }
        return places(message, name).any { at -> !joins(message.getOrNull(at.first - 1)) && ends(message, at.last + 1) &&
            longer.none { at.first in it && at.last in it } }
    }

    private fun places(message: String, name: String): List<IntRange> =
        generateSequence(message.indexOf(name, ignoreCase = true)) { message.indexOf(name, it + 1, ignoreCase = true) }
            .takeWhile { it >= 0 }.map { it until it + name.length }.toList()

    /** "plan.pdf." ends a sentence; "plan.pdf.bak", "plan.pdf-old" and "plan.pdf~" are other files. */
    private fun ends(message: String, at: Int): Boolean {
        val rest = message.drop(at).takeWhile { it.isLetterOrDigit() || it in "._-~" }
        return '~' !in rest && rest.none(Char::isLetterOrDigit)
    }

    suspend fun permits(context: Context, file: String): Boolean {
        if (coroutineContext[ChatProject] == null) return true
        return ChatHistoryManager.scopeSnapshot(context)?.let { snapshot ->
            val root = context.filesDir.canonicalFile
            val name = leaf(file)
            val physicallyAmbiguous = listOf(File(root, "documents/$name"), File(root, "documents/created/$name"),
                File(root, "agent_outputs/$name")).count { it.isFile && it.canonicalFile == it } > 1
            permits(file, physicallyAmbiguous) { snapshot }
        } ?: false
    }

    /** A model listing is not consent to reveal every other project's filenames or to open approval cards. */
    internal suspend fun listable(context: Context, file: String): Boolean {
        val project = coroutineContext[ChatProject]?.name.orEmpty()
        val snapshot = ChatHistoryManager.scopeSnapshot(context) ?: return false
        return foreign(snapshot, file, project) == null
    }

    /** No chat in this work (background): as before, since nothing there belongs to another chat. */
    internal suspend fun permits(file: String, physicallyAmbiguous: Boolean = false, sessions: () -> List<ChatSession>): Boolean {
        val project = coroutineContext[ChatProject]?.name ?: return true
        val chats = sessions()
        val from = foreign(chats, file, project)
        return from == null || coroutineContext[PhoneIntents.UnattendedKey] == null && agreed(file, from, chats, physicallyAmbiguous)
    }

    /** A file of another project: only when his own words name it, or he says yes to it now. */
    private suspend fun agreed(file: String, from: String, chats: List<ChatSession>, physicallyAmbiguous: Boolean): Boolean {
        val owner = coroutineContext[PhoneIntents.Owner]?.text.orEmpty()
        val known = chats.flatMapTo(HashSet()) { chat -> chat.everyMessage.flatMap { it.attachments + it.outputs } }
        val name = leaf(file)
        val reference = if ('/' in file) file else "./$name"
        fun explicitlyNamed(path: String) = places(owner, path).any { at ->
            val before = owner.getOrNull(at.first - 1)
            !joins(before) && before !in listOf('/', '\\') && ends(owner, at.last + 1)
        }
        val qualifiedMention = listOf("created/$name", "agent_outputs/$name", "./$name").any(::explicitlyNamed)
        val exactRequired = physicallyAmbiguous || qualifiedMention || known.any { '/' in it && it != reference && leaf(it) == name }
        return (if (exactRequired) explicitlyNamed(reference) else named(owner, file, known)) ||
            coroutineContext[OtherProjectConsent]?.approve(if (exactRequired) reference else name, from) == true
    }

    private fun leaf(file: String) = file.substringAfterLast('/').trim()
    private fun joins(before: Char?) = before != null && (before.isLetterOrDigit() || before in "._-")
}

/** Given only to a turn that has its own approval card. A yes holds for that file in that turn. */
internal class OtherProjectConsent(private val authorization: ToolAuthorization) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<OtherProjectConsent> {
        const val TOOL = "approve_file_of_other_project"
        const val ALL = "approve_search_of_all_projects"
        fun words(arguments: JSONObject): String = arguments.getString("project").let { project ->
            if (project.isBlank()) tr("من محادثة خارج المشاريع") else tr("من مشروع: %s", project)
        }
    }

    /** His other projects and chats, for one search of his memory in this turn. */
    suspend fun approveAll(): Boolean = ALL in agreed || JSONObject().let { arguments ->
        authorization.approved(NativeToolCall(UUID.randomUUID().toString(), ALL, arguments.toString()), arguments)
            .also { if (it) agreed += ALL } }

    private val agreed = ConcurrentHashMap.newKeySet<String>()

    suspend fun approve(file: String, project: String): Boolean {
        if (file in agreed) return true
        val arguments = JSONObject().put("file", file).put("project", project)
        return authorization.approved(NativeToolCall(UUID.randomUUID().toString(), TOOL, arguments.toString()), arguments)
            .also { if (it) agreed += file }
    }
}
