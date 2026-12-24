package org.ecangi.agent.e2e

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.TemporaryChat
import org.ecangi.agent.cleanv2.components.learningScreen
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cognitive.Lessons
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.learning.ExperienceObserver
import org.ecangi.agent.iaaa.learning.ExperienceStore
import org.ecangi.agent.iaaa.learning.LearningModule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDateTime
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** Advanced Learning on Android: real encrypted store, real memory, the real screen and his taps. */
@RunWith(AndroidJUnit4::class)
class LearningAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val file get() = File(app.filesDir, ExperienceStore.FILE_NAME)
    private val memory get() = MemoryProvider.getOrInit { File(app.filesDir, "sovereign_memory.json") }
    private val now = LocalDateTime.now()
    private val refusal = AgentAnswer("", listOf(ToolExecutionRecord("1", "dial", false, "DENIED_BY_OWNER")), 1)

    private fun clean() {
        listOf("", ".prev", ".tmp").forEach { File(file.path + it).delete() }
        runBlocking {
            memory.recallAll().filter { it.key.startsWith(Lessons.PREFIX) }.forEach { memory.forgetKey(it.key) }
        }
    }
    @Before fun start() {
        clean()
        ScreenPolicy.resume(byOwner = true)
        assertTrue(ModuleRegistry.forApp(app).setEnabled(LearningModule.ID, true))
    }
    @After fun end() { ScreenPolicy.resume(byOwner = true); clean() }

    private fun declines() = ExperienceObserver.store(app).load().days.values.sumOf { it.tools["dial"]?.declined ?: 0 }

    /** The same call ChatTurn makes at the end of a request he typed, plus what [extra] marks it as. */
    private fun count(at: LocalDateTime = now, extra: CoroutineContext = EmptyCoroutineContext) =
        runBlocking(PhoneIntents.Owner("اتصل بسامي") + extra) { ExperienceObserver.observed(app, refusal, at) }

    @Test fun aScheduledTaskOrATemporaryChatIsNotHisHabit() {
        count(extra = PhoneIntents.Unattended)
        count(extra = TemporaryChat)
        assertTrue(ExperienceObserver.store(app).load().days.isEmpty())
    }

    @Test fun nothingIsCountedWhileSwitchedOffOrStopped() {
        count()
        assertEquals(1, declines())
        assertTrue("sealed with the phone's key", MemoryCrypto.isSealed(file.readBytes()))
        assertTrue(ModuleRegistry.forApp(app).setEnabled(LearningModule.ID, false))
        count()
        assertTrue(ModuleRegistry.forApp(app).setEnabled(LearningModule.ID, true))
        ScreenPolicy.stopAll(byOwner = true)
        count()
        ScreenPolicy.resume(byOwner = true)
        assertEquals(1, declines())
    }

    /** AL-01 on Android: Stop or the switch at the first use of the key, between the check and the write. */
    @Test fun nothingIsWrittenWhenHeStopsOrSwitchesOffBetweenTheCheckAndTheWrite() {
        val registry = ModuleRegistry.forApp(app)
        count()
        assertEquals(1, declines())
        val real = checkNotNull(DeviceKey.get())
        val here = Thread.currentThread()
        val stopped = { ScreenPolicy.stopAll(byOwner = true); ScreenPolicy.resume(byOwner = true) }
        val switched = { listOf(false, true).forEach { registry.setEnabled(LearningModule.ID, it) } }
        for (revoke in listOf(stopped, switched)) {
            var pending = true
            DeviceKey.override = {
                if (pending && Thread.currentThread() === here) { pending = false; revoke() }
                real
            }
            try { count() } finally { DeviceKey.override = null }
            assertFalse("the step ran", pending)
            assertEquals(1, declines())
        }
        count()
        assertEquals(2, declines())
    }

    @Test fun hisTapTurnsARepeatedRefusalIntoARuleAndHisTapDropsIt() {
        repeat(2) { count() }
        repeat(2) { count(now.minusDays(1)) }
        repeat(2) { count(now.minusDays(2)) }
        // The screen can only show what was counted: say exactly which precondition failed instead of timing out.
        assertTrue("learning switch is off", ModuleRegistry.forApp(app).isEnabled(LearningModule.ID))
        assertTrue("a restore left pending by an earlier test", !MemoryBackup.restorePending(app))
        assertTrue("Stop is still on", !ScreenPolicy.stopped.get())
        val counted = ExperienceObserver.store(app).load().days
        assertEquals("three separate days were counted: $counted", 3, counted.size)
        assertEquals("six declines were counted", 6, declines())
        fun note() = runBlocking { Lessons.note(memory.recallAll()) }
        assertEquals("", note())
        compose.setContent { MaterialTheme { learningScreen {} } }
        compose.waitUntil(WAIT) {
            compose.onAllNodes(hasTestTag("learning-declined:dial")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("learning-declined:dial").performScrollTo().assertIsDisplayed()
        assertEquals("showing it changes nothing", "", note())
        compose.onNodeWithTag("approve-declined:dial").performScrollTo().performClick()
        compose.waitUntil(WAIT) { note().contains("He often declines dial") }
        val key = runBlocking { memory.recallAll().single { it.key.startsWith(Lessons.PREFIX) }.key }
        compose.waitUntil(WAIT) { compose.onAllNodes(hasTestTag("drop-$key")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("drop-$key").performScrollTo().performClick()
        compose.waitUntil(WAIT) { note().isEmpty() }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasTestTag("learning-declined:dial")).fetchSemanticsNodes().isEmpty())
    }

    private companion object { const val WAIT = 20_000L }
}
