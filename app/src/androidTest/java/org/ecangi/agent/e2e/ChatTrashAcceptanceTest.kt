package org.ecangi.agent.e2e

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(AndroidJUnit4::class)
class ChatTrashAcceptanceTest {
    @Test fun anExplicitTrashDecisionSurvivesAtomicFileReloadAndAStaleSave() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "trash-test-" + UUID.randomUUID())
        assertTrue(dir.mkdir())
        val isolated = object : ContextWrapper(context) {
            override fun getFilesDir(): File = dir
        }
        val previous = DeviceKey.override
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        try {
            DeviceKey.override = { key }
            val active = ChatSession("fixture", "Test", listOf(ChatMessage("user", "Before", 100)), 100)
            assertTrue(ChatHistoryManager.saveSessions(isolated, listOf(active)))
            val trashed = ChatHistoryManager.setTrashed(isolated, active, true)!!
            assertTrue(ChatHistoryManager.loadSessions(isolated).single().trashed)
            val later = active.copy(messages = active.messages + ChatMessage("assistant", "Later", 101), updatedAt = 101)
            assertTrue(ChatHistoryManager.saveSessions(isolated, listOf(later)))
            assertTrue(ChatHistoryManager.loadSessions(isolated).single().trashed)
            val restored = ChatHistoryManager.setTrashed(isolated, trashed, false)!!
            assertFalse(restored.trashed)
            assertTrue(ChatHistoryManager.saveSessions(isolated, listOf(trashed)))
            val disk = ChatHistoryManager.loadSessions(isolated).single()
            assertFalse(disk.trashed)
            assertEquals(restored.trashRevision, disk.trashRevision)
            assertEquals("Later", disk.messages.last().content)
        } finally {
            DeviceKey.override = previous
            dir.deleteRecursively()
        }
    }
    @Test fun historyRenameIsVerifiedAndCannotOverwriteAKeyUnavailableStore() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "rename-test-" + UUID.randomUUID())
        assertTrue(dir.mkdir())
        val isolated = object : ContextWrapper(context) { override fun getFilesDir(): File = dir }
        val previous = DeviceKey.override
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        try {
            DeviceKey.override = { key }
            val saved = ChatSession("fixture", "Original", listOf(ChatMessage("user", "Synthetic", 100)), 100)
            assertTrue(ChatHistoryManager.saveSessions(isolated, listOf(saved)))
            val file = File(dir, "chat_sessions.json")
            val before = file.readBytes()
            DeviceKey.override = { null }
            assertNull(ChatHistoryManager.rename(isolated, saved, "Not committed"))
            assertArrayEquals(before, file.readBytes())
            DeviceKey.override = { key }
            assertEquals("Original", ChatHistoryManager.loadSessions(isolated).single().title)
            assertEquals("Committed", ChatHistoryManager.rename(isolated, saved, "Committed")?.title)
            val stale = saved.copy(updatedAt = 101, messages = saved.messages + ChatMessage("assistant", "Later", 101))
            assertTrue(ChatHistoryManager.saveSessions(isolated, listOf(stale)))
            val reloaded = ChatHistoryManager.loadSessions(isolated).single()
            assertEquals("Committed", reloaded.title)
            assertEquals("Later", reloaded.messages.last().content)
        } finally {
            DeviceKey.override = previous
            dir.deleteRecursively()
        }
    }

}
