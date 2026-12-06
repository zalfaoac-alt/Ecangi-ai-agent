package org.ecangi.agent.e2e

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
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
}
