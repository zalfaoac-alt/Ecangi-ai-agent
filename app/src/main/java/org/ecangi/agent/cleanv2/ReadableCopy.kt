package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.projects.ProjectTools
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * PRC-14: everything he gave Eagle, as files he can read without Eagle: each chat, what Eagle remembers, his projects
 * and
 * the pages it read. Passwords and card numbers are left out. It is written straight to the place he chose, so no
 * readable copy stays inside Eagle.
 */
internal object ReadableCopy {
    private const val SECOND = 1000L

    data class Data(val chats: List<ChatSession>, val facts: List<FactStore.Fact>, val notes: List<SovereignMemory.Entry>,
                    val projects: List<ProjectStore.Project>, val pages: List<SourceLedger.Entry>)

    /** Throws when a part cannot be read: a copy that lacks something is never called whole. */
    suspend fun gather(context: Context): Data {
        val chats = ChatHistoryManager.loadSessions(context)
        val facts = DeepMemory.facts(context)
        check(!ChatHistoryManager.unreadable && facts.healthy()) { "not readable now" }
        return Data(chats, facts.all(),
            MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }.recallAll(),
            ProjectTools.store(context).all(), SourceLedger(context.filesDir).list())
    }

    fun write(data: Data, out: OutputStream) = ZipOutputStream(out.buffered()).use { zip ->
        fun put(name: String, words: String) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(words.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        put(tr("الذاكرة") + ".md", memory(data))
        if (data.projects.isNotEmpty()) put(tr("المشاريع") + ".md", projects(data.projects))
        if (data.pages.isNotEmpty()) put(tr("الصفحات التي قرأها") + ".md",
            data.pages.joinToString("\n") { "- " + day(it.fetchedAt * SECOND) + " · " + BackupSecretValues.text(it.url) })
        val used = HashSet<String>()
        data.chats.sortedBy { it.updatedAt }.forEach { chat ->
            val name = FilePickerHelper.freeName(ChatExport.fileName(BackupSecretValues.text(chat.title), day(chat.updatedAt))) { it.lowercase() in used }
            used += name.lowercase()
            put(tr("المحادثات") + "/" + name, ChatExport.markdown(chat))
        }
    }

    private fun memory(data: Data) = buildString {
        appendLine("# " + tr("ما يتذكره Eagle عنك"))
        data.facts.filterNot { FactStore.isCredentialSlot(it.slot) }.sortedBy { it.updated }.forEach { fact ->
            append("- " + BackupSecretValues.text(fact.text) + " · " + day(fact.updated))
            appendLine(if (fact.project.isBlank()) "" else " · " + tr("من مشروع: %s", BackupSecretValues.text(fact.project)))
        }
        if (data.notes.isEmpty()) return@buildString
        appendLine().appendLine("## " + tr("ما طلبت منه أن يحفظه"))
        data.notes.filterNot { FactStore.isCredentialSlot(it.key) }.sortedBy { it.timestamp }.forEach {
            appendLine("- " + BackupSecretValues.text(it.key) + ": " + BackupSecretValues.text(it.value) + " · " + day(it.timestamp)) }
    }

    private fun projects(all: List<ProjectStore.Project>) = all.joinToString("\n\n") { project ->
        (listOf("# " + project.name, project.objective, project.state) +
            project.entries.map { "- " + it.text + if (it.due.isBlank()) "" else " (" + it.due + ")" })
            .filter { it.isNotBlank() }.joinToString("\n") { BackupSecretValues.text(it) }
    }

    private fun day(at: Long): String =
        java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
}
