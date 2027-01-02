package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.ThreadLedger
import org.ecangi.agent.iaaa.deepmemory.erased
import org.ecangi.agent.iaaa.library.ResearchLibrary
import org.ecangi.agent.iaaa.skills.SkillStore
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * PRC-15: he deletes one kind of his data at a time, for good, after he was told what goes and how much. There is no
 * button for everything at once. Each deletion is read back; "deleted" is said only when nothing of it is left.
 */
internal object DataErasure {
    enum class Area { CHATS, MEMORY, LIBRARY, PAGES, FILES }

    fun name(area: Area): String = when (area) {
        Area.CHATS -> tr("كل المحادثات")
        Area.MEMORY -> tr("كل ما يتذكره Eagle عنك")
        Area.LIBRARY -> tr("كل بحوث المكتبة")
        Area.PAGES -> tr("قائمة الصفحات التي قرأها")
        Area.FILES -> tr("الملفات المحفوظة داخل Eagle")
    }

    /** How many things would go; null when it cannot be read now, and then nothing may be deleted. */
    suspend fun count(context: Context, area: Area): Int? = runCatching {
        when (area) {
            Area.CHATS -> ChatHistoryManager.loadSessions(context).size.takeUnless { ChatHistoryManager.unreadable }
            Area.MEMORY -> facts(context)?.let { it.size + notes(context).run { recallAll().size + trashed().size } +
                ThreadLedger.of(context).all().size + SkillStore.of(context).all().size }
            Area.LIBRARY -> ResearchLibrary.of(context).run { all().size + all(trash = true).size }
            Area.PAGES -> SourceLedger(context.filesDir).list().size
            Area.FILES -> files(context.filesDir).size
        }
    }.getOrNull()

    /** True only when nothing of [area] is left. Not on the main thread. */
    suspend fun erase(context: Context, area: Area): Boolean {
        if (count(context, area) == null) return false
        runCatching {
            when (area) {
                Area.CHATS -> chats(context)
                Area.MEMORY -> memory(context)
                Area.LIBRARY -> ResearchLibrary.of(context).run {
                    (all() + all(trash = true)).mapTo(HashSet()) { it.id }.let { trash(it); erase(it) }
                }
                Area.PAGES -> SourceLedger(context.filesDir).run { list().forEach { delete(it.sourceId) } }
                Area.FILES -> files(context.filesDir).forEach { it.delete() }
            }
        }
        // His automatic copy is written again without them; a copy that fails is said by the backup's own notice.
        if (area == Area.MEMORY) runCatching { MemoryBackup.autoBackup(context) }
        if (area == Area.LIBRARY) org.ecangi.agent.iaaa.library.LibraryCopies.run(context)
        return count(context, area) == 0
    }

    private suspend fun memory(context: Context) = MemoryBackup.changeMemory(context, Unit) {
        DeepMemory.facts(context).erase(facts(context).orEmpty().map { it.id })
        notes(context).run { clear(); emptyTrash() }
        ThreadLedger.of(context).run { all().forEach { delete(it.id) } }
        SkillStore.of(context).clear()
    }

    private suspend fun chats(context: Context) {
        val binned = ChatHistoryManager.loadSessions(context).mapNotNull {
            if (it.trashed) it else ChatHistoryManager.setTrashed(context, it, true) }
        ChatDeletion.forGood(context, binned)
        check(ChatDrafts(context).clear()) { "unsent words are still on the phone" }
    }

    private fun facts(context: Context) = DeepMemory.facts(context).run {
        if (healthy()) all(includeTrashed = true).filterNot { it.erased } else null }

    private fun notes(context: Context) = MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }

    /** The files he attached and those Eagle made; nothing else of Eagle lies in these two folders. */
    internal fun files(root: File): List<File> = listOf("documents", "agent_outputs").flatMap { name ->
        val directory = File(root, name).toPath()
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) emptyList()
        else Files.walk(directory).use { paths ->
            paths.iterator().asSequence().filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.map {
                it.toFile() }.toList()
        }
    }
}
