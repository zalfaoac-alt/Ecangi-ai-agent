package org.ecangi.agent.e2e

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.deepmemory.ArchiveHolder
import org.ecangi.agent.iaaa.deepmemory.ArchiveQuery
import org.ecangi.agent.iaaa.deepmemory.ArchiveSearch
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.MemorySearch
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** EAG-013 on the real stores (vault, encrypted chats and summaries): a trashed chat leaves nothing in memory search. */
@RunWith(AndroidJUnit4::class)
class TrashedChatRecallDeviceTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun aTrashedConversationIsNotRecalledUntilItIsRestored() = runBlocking<Unit> {
        val tag = UUID.randomUUID().toString().take(6)
        val start = System.currentTimeMillis() - 10_000_000 - (0..1_000_000).random()
        fun chat(id: String, first: Long, words: String) = ChatSession(id, id, listOf(
            ChatMessage("user", "the pharmacy $words $tag", first), ChatMessage("assistant", "noted", first + 1)), first + 1)
        val kept = chat("kept-$tag", start, "on Bliss street")
        val gone = chat("gone-$tag", start + 10, "secret-gone-marker")
        ChatHistoryManager.saveSessions(ctx, listOf(kept, gone))
        // Keyed by a message inside the chat, as the 10-message window produces for longer chats.
        DeepMemory.summaries(ctx).put(gone.messages.last().timestamp.toString(), 2, "pharmacy secret-gone-marker summary $tag")
        DeepMemory.summaries(ctx).put((start - 999_999).toString(), 2, "pharmacy orphan-marker summary $tag")   // its chat is gone
        val stored = ChatHistoryManager.loadSessions(ctx).single { it.id == gone.id }
        val trashed = requireNotNull(ChatHistoryManager.setTrashed(ctx, stored, true))
        val memory = SovereignMemory(MemoryStore(File(ctx.cacheDir, "trash-recall-$tag.json")))

        val hits = MemorySearch.search("pharmacy $tag", MemorySearch.corpus(ctx, memory), limit = 20).map { it.text }
        assertTrue("the kept chat is found: $hits", hits.any { "Bliss" in it })
        assertTrue("nothing from the trashed chat: $hits", hits.none { "secret-gone-marker" in it })
        assertTrue("nothing from a chat deleted for good: $hits", hits.none { "orphan-marker" in it })

        requireNotNull(ChatHistoryManager.setTrashed(ctx, trashed, false))
        val after = MemorySearch.search("pharmacy $tag", MemorySearch.corpus(ctx, memory), limit = 20).map { it.text }
        assertTrue("restored chat is found again: $after", after.any { "secret-gone-marker" in it })
    }

    /** CHT-07 on the real stores: with the chat go its summary and its rows in the encrypted search index. */
    @Test fun aChatDeletedForGoodLeavesNoSummaryAndNoSearchRow() = runBlocking<Unit> {
        val tag = UUID.randomUUID().toString().take(6)
        val at = System.currentTimeMillis() - 30_000_000 - (0..1_000_000).random()
        val chat = ChatSession("bye-$tag", "bye", listOf(ChatMessage("user", "zircon$tag plan", at),
            ChatMessage("assistant", "noted", at + 1)), at + 1)
        ChatHistoryManager.saveSessions(ctx, listOf(chat))
        val index = requireNotNull(ArchiveHolder.get(ctx))
        while (!ArchiveSearch.sync(ChatHistoryManager.loadSessions(ctx), index)) Unit
        val match = requireNotNull(ArchiveQuery.match("zircon$tag"))
        assertTrue("indexed first", index.search(match, 5).any { it.ref == "chat:${chat.id}:$at" })
        DeepMemory.summaries(ctx).put(at.toString(), 2, "summary zircon$tag")
        val trashed = requireNotNull(ChatHistoryManager.setTrashed(ctx, chat, true))

        val gone = org.ecangi.agent.cleanv2.ChatDeletion.forGood(ctx, listOf(trashed))
        assertTrue(gone?.map { it.id } == listOf(chat.id))
        assertTrue(ChatHistoryManager.loadSessions(ctx).none { it.id == chat.id })
        assertTrue("no row is left", index.search(match, 5).isEmpty() && chat.id !in index.marks())
        assertTrue("no summary is left", DeepMemory.summaries(ctx).get(at.toString()) == null)
    }

    /** CHT-20 on the real stores: a chat in a project searches only that project, unless he asks for all. */
    @Test fun aProjectChatSearchesOnlyItsProject() = runBlocking<Unit> {
        val tag = UUID.randomUUID().toString().take(6)
        val at = System.currentTimeMillis() - 50_000_000 - (0..1_000_000).random()
        fun chat(project: String, time: Long) = ChatSession("$project-$tag", project, listOf(
            ChatMessage("user", "supplier$tag of $project", time), ChatMessage("assistant", "noted", time + 1)), time + 1, project = project)
        ChatHistoryManager.saveSessions(ctx, listOf(chat("Villa$tag", at), chat("Shop$tag", at + 10)))
        val memory = SovereignMemory(MemoryStore(File(ctx.cacheDir, "project-recall-$tag.json")))
        suspend fun found(project: String?) = withContext(ChatProject(project)) {
            MemorySearch.search("supplier$tag", MemorySearch.corpus(ctx, memory), limit = 20).joinToString("\n") { it.text } }
        found("Villa$tag").let { assertTrue(it, it.contains("of Villa$tag") && !it.contains("of Shop$tag")) }
        listOf("", null).forEach { all -> found(all).let {
            assertTrue(it, it.contains("[project: Villa$tag]") && it.contains("[project: Shop$tag]")) } }
    }
}
