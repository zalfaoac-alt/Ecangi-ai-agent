package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.cognitive.Lessons
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InitialMemoryContextTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var phone: FakePhone
    private lateinit var memory: SovereignMemory
    private val lesson = "synthetic amber orchard lesson"
    private val question = "What is the current device time?"
    private val previousEnabled = DeepMemory.enabled

    @Before fun start() = runBlocking<Unit> {
        phone = FakePhone(tmp.root)
        phone.start()
        MemorySwitch.set(phone, false)
        DeepMemory.enabled = { false }
        memory = SovereignMemory(MemoryStore(File(phone.filesDir, "synthetic-memory.json")),
            MemoryStore(File(phone.filesDir, "synthetic-trash.json")))
        memory.remember(Lessons.key(lesson), lesson)
        assertTrue(Lessons.note(memory.recallAll()).contains(lesson))
    }

    @After fun stop() {
        DeepMemory.enabled = previousEnabled
        FakePhone.stop()
    }

    private fun base() = JSONArray().put(JSONObject().put("role", "user").put("content", question))

    @Test fun enabledGatherKeepsLessonButARevokedProjectionKeepsOnlyLegitimateQuestion() = runBlocking {
        val fence = MemoryReplayFence(MemorySwitch.permit(phone))
        withContext(fence) {
            val result = InitialMemoryContext.gather(phone, memory, question, emptyList(), base())
            assertTrue(fence.project(result.messages).toString().contains(lesson))
            MemorySwitch.set(phone, true)
            val projected = fence.project(result.messages).toString()
            assertFalse(projected.contains(lesson))
            assertTrue(projected.contains(question))
            assertEquals(lesson, memory.recall(Lessons.key(lesson)).single().value)
        }
    }

    /** An unfinished restore is said with the same status as everywhere else, and nothing stored is shown. */
    @Test fun anUnfinishedRestoreIsSaidWithItsStatusAndShowsNothing() = runBlocking {
        DeepMemory.enabled = { true }
        File(phone.filesDir, "memory-restore-progress").writeText("EAGLE-RESTORE-1B " + "0".repeat(64) + " 1")
        assertTrue(MemoryBackup.restorePending(phone))
        withContext(MemoryReplayFence(MemorySwitch.permit(phone)) { !MemoryBackup.restorePending(phone) }) {
            val messages = InitialMemoryContext.gather(phone, memory, question, emptyList(), base()).messages
            val said = (0 until messages.length()).map { messages.getJSONObject(it).getString("content") }
            assertTrue("$said", said.any { it.startsWith("MEMORY STATUS: RESTORE_PENDING") })
            assertFalse("$said", said.any { it.contains(lesson) })
        }
    }

    @Test fun alreadyOffGatherExcludesTheStoredLessonWithoutErasure() = runBlocking {
        MemorySwitch.set(phone, true)
        val fence = MemoryReplayFence(MemorySwitch.permit(phone))
        withContext(fence) {
            val result = InitialMemoryContext.gather(phone, memory, question, emptyList(), base())
            assertFalse(result.messages.toString().contains(lesson))
            assertTrue(result.messages.toString().contains(question))
            assertTrue(result.reasonFacts.isEmpty())
            assertEquals(lesson, memory.recall(Lessons.key(lesson)).single().value)
        }
    }
}
