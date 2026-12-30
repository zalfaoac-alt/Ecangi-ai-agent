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

@RunWith(AndroidJUnit4::class)
class ChatTrashAcceptanceTest {
    @Test fun anExplicitTrashDecisionSurvivesAtomicFileReloadAndAStaleSave() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "trash-test-" + UUID.randomUUID())
        assertTrue(dir.mkdir())
        val isolated = object : ContextWrapper(context) {
            override fun getFilesDir(): File = dir
        }
        try {
            withChatTrashFixtureKey {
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
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}

/** The synthetic directory isolates the test data. Keep the actual Android key; never replace a process-global key. */
internal inline fun withChatTrashFixtureKey(block: () -> Unit) {
    DeviceKey.init(InstrumentationRegistry.getInstrumentation().targetContext)
    check(DeviceKey.override == null) { "another test's key override is still active" }
    checkNotNull(DeviceKey.get()) { "the emulator memory key must be available" }
    block()
}
