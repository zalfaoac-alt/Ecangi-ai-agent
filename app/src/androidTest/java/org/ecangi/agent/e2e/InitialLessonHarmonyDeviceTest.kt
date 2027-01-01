package org.ecangi.agent.e2e

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.cognitive.Lessons
import org.ecangi.agent.iaaa.deepmemory.*
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** H1/H5: legitimate stored lesson -> initial system context -> actual ChatTurn clock route -> next model request.
 * Synthetic data only; isolate the learned-preference layer from automatic fact extraction. */
@RunWith(AndroidJUnit4::class)
class InitialLessonHarmonyDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private enum class Cut { ON, OFF_AT_START, OFF_DURING_PREPARE, ABA_DURING_PREPARE,
        OFF_AFTER_GATHER, ABA_AFTER_GATHER, OFF_AFTER_FIRST, ABA_AFTER_FIRST, RESTORE_PENDING }
    private data class Seen(val initial: Boolean, val later: Boolean, val offered: Boolean)

    private suspend fun exercise(cut: Cut): Seen {
        assertTrue("fresh emulator only", Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        val priorOff = MemorySwitch.off(app)
        val priorMemory = DeepMemory.enabled
        val priorOverride = ModelProviderFactory.modelOverride
        val priorLocal = StrictLocal.on()
        val tag = UUID.randomUUID().toString().take(8)
        val lesson = "synthetic amber lesson for orchard $tag"
        val key = Lessons.key(lesson)
        val memory = SovereignMemory(MemoryStore(File(app.cacheDir, "harmony-lesson-$tag.json")),
            MemoryStore(File(app.cacheDir, "harmony-lesson-trash-$tag.json")))
        val journal = File(app.filesDir, "memory-restore-progress")
        val captured = mutableListOf<Boolean>()
        var offered = false
        var createdCheckpoint = false
        try {
            DeviceKey.init(app)
            assertFalse("fresh emulator is not stopped", ScreenPolicy.stopped.get())
            assertFalse("no inherited pending restore", MemoryBackup.restorePending(app))
            StrictLocal.set(app, false)
            MemorySwitch.set(app, false)
            DeepMemory.enabled = { false }
            memory.remember(key, lesson)
            assertEquals(lesson, memory.recall(key).single().value)
            assertTrue("positive lesson-render control", Lessons.note(memory.recallAll()).contains(lesson))
            if (cut == Cut.OFF_AT_START) MemorySwitch.set(app, true)
            if (cut == Cut.RESTORE_PENDING) {
                assertFalse("no pre-existing checkpoint", journal.exists())
                journal.writeText("EAGLE-RESTORE-1B " + "0".repeat(64) + " 1")
                createdCheckpoint = true
                assertTrue("actual restore authority sees synthetic pending record", MemoryBackup.restorePending(app))
            }
            ModelProviderFactory.modelOverride = {
                // ChatTurn constructs the model only after producing the initial system context.
                if (cut == Cut.OFF_AFTER_GATHER || cut == Cut.ABA_AFTER_GATHER) {
                    MemorySwitch.set(app, true)
                    if (cut == Cut.ABA_AFTER_GATHER) MemorySwitch.set(app, false)
                }
                object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    captured += messages.toString().contains(lesson)
                    if (captured.size == 1) {
                        offered = tools.toString().contains("\"recall\"")
                        assertTrue("unrelated local clock offered", tools.toString().contains("\"get_time\""))
                        if (cut == Cut.OFF_AFTER_FIRST || cut == Cut.ABA_AFTER_FIRST) {
                            MemorySwitch.set(app, true)
                            if (cut == Cut.ABA_AFTER_FIRST) MemorySwitch.set(app, false)
                        }
                        return ModelTurn(null, listOf(NativeToolCall("harmony-clock", "get_time", "{}")))
                    }
                    return ModelTurn("""{"mode":"chat","answer":"synthetic harmony answer","citations":[]}""")
                }
            } }
            val answer = withContext(ChatProject("")) {
                ChatTurn.run(app, memory, DenyAllAuthorizations(), "What is the current device time?", emptyList(),
                    prepare = {
                        if (cut == Cut.OFF_DURING_PREPARE || cut == Cut.ABA_DURING_PREPARE) {
                            MemorySwitch.set(app, true)
                            if (cut == Cut.ABA_DURING_PREPARE) MemorySwitch.set(app, false)
                        }
                        "What is the current device time?"
                    })
            }
            assertTrue("clock succeeded", answer.toolResults.any { it.id == "harmony-clock" && it.success })
            assertTrue("normal answer continued", answer.text.contains("synthetic harmony answer"))
            assertTrue("at least two actual fake model requests", captured.size >= 2)
            return Seen(captured.first(), captured.drop(1).any { it }, offered)
        } finally {
            ModelProviderFactory.modelOverride = priorOverride
            DeepMemory.enabled = priorMemory
            if (createdCheckpoint) {
                // Remove only the synthetic checkpoint written by this fresh-emulator test.
                journal.delete()
                MemoryBackup.holdIfPending(app)
            }
            MemorySwitch.set(app, priorOff)
            StrictLocal.set(app, priorLocal)
            assertEquals("original synthetic lesson still present", lesson, memory.recall(key).single().value)
        }
    }

    @Test fun authorizedInitialLessonRemainsAcrossOrdinaryClock() = runBlocking<Unit> {
        val seen = exercise(Cut.ON)
        assertTrue("positive first request lesson", seen.initial)
        assertTrue("positive later request lesson", seen.later)
    }

    @Test fun initiallyOffNeverSendsStoredLesson() = runBlocking<Unit> {
        val seen = exercise(Cut.OFF_AT_START)
        assertFalse("stored lesson reached first request despite OFF", seen.initial)
        assertFalse("stored lesson reached later request despite OFF", seen.later)
        assertFalse("memory tools offered with OFF", seen.offered)
    }

    @Test fun offDuringPreparationCannotExposeInitialLesson() = runBlocking<Unit> {
        val seen = exercise(Cut.OFF_DURING_PREPARE)
        assertFalse("stored lesson reached first request after OFF during preparation", seen.initial)
        assertFalse("stored lesson reached later request after OFF during preparation", seen.later)
        assertFalse("memory tools offered after OFF", seen.offered)
    }

    @Test fun offAfterGatherCannotExposeInitialLesson() = runBlocking<Unit> {
        val seen = exercise(Cut.OFF_AFTER_GATHER)
        assertFalse("stored lesson reached first request after OFF between gather and send", seen.initial)
        assertFalse("stored lesson reached later request after OFF between gather and send", seen.later)
        assertFalse("memory tools offered after OFF between gather and send", seen.offered)
    }

    @Test fun offOnAfterGatherCannotExposeInitialLesson() = runBlocking<Unit> {
        val seen = exercise(Cut.ABA_AFTER_GATHER)
        assertFalse("stored lesson reached first request after OFF/ON between gather and send", seen.initial)
        assertFalse("stored lesson reached later request after OFF/ON between gather and send", seen.later)
        assertFalse("memory tools offered after OFF/ON between gather and send", seen.offered)
    }

    @Test fun offOnDuringPreparationCannotRenewOldLessonAuthority() = runBlocking<Unit> {
        val seen = exercise(Cut.ABA_DURING_PREPARE)
        assertFalse("stored lesson reached first request under revoked original turn", seen.initial)
        assertFalse("stored lesson reached later request under revoked original turn", seen.later)
        assertFalse("memory tools offered under revoked original turn", seen.offered)
    }

    @Test fun initialLessonCannotBeReplayedAfterOff() = runBlocking<Unit> {
        val seen = exercise(Cut.OFF_AFTER_FIRST)
        assertTrue("legitimate initial lesson while ON", seen.initial)
        assertFalse("initial lesson replayed after OFF", seen.later)
    }

    @Test fun initialLessonCannotBeReplayedAfterOffOn() = runBlocking<Unit> {
        val seen = exercise(Cut.ABA_AFTER_FIRST)
        assertTrue("legitimate initial lesson while ON", seen.initial)
        assertFalse("initial lesson replayed after OFF/ON", seen.later)
    }

    @Test fun pendingRestoreCannotExposeStoredLesson() = runBlocking<Unit> {
        val seen = exercise(Cut.RESTORE_PENDING)
        assertFalse("stored lesson reached first request with pending restore", seen.initial)
        assertFalse("stored lesson reached later request with pending restore", seen.later)
    }
}
