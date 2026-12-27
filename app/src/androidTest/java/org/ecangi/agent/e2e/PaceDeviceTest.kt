package org.ecangi.agent.e2e

import android.app.Instrumentation
import android.content.ComponentCallbacks2
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.perf.FreezeWatch
import org.ecangi.agent.iaaa.perf.PaceDay
import org.ecangi.agent.iaaa.perf.PaceLog
import org.ecangi.agent.iaaa.perf.PaceWatch
import org.ecangi.agent.iaaa.perf.PhoneUse
import org.ecangi.agent.iaaa.perf.PhoneUseReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** REL-01, 02, 03, 05, 06, 07: what Eagle measures of itself, on the real screen. */
@RunWith(AndroidJUnit4::class)
class PaceDeviceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val instrumentation: Instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext

    @Before fun startCounting() { File(app.filesDir, "diag/" + PaceLog.NAME).delete() }

    private fun measured(): PaceDay {
        PaceWatch.save(app)
        return PaceWatch.log(app).days().values.fold(PaceDay()) { all, day -> all + day }
    }

    private fun writable() = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()

    private fun leaveAndReturn() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    }

    /** Positive control: a frozen screen is found, timed, and its place is named. */
    @Test fun aFrozenScreenIsFoundWithItsPlace() {
        compose.waitUntil(20_000, ::writable)
        SystemClock.sleep(1_500)
        Handler(Looper.getMainLooper()).post { holdTheScreen() }
        SystemClock.sleep(HOLD + 1_500)
        val seen = measured()
        assertTrue("$seen", seen.freezes >= 1)
        val worst = requireNotNull(seen.worst)
        assertTrue("$worst", worst.ms in FreezeWatch.FREEZE_MS..HOLD + 5_000)
        assertTrue("$worst", worst.where.any { "holdTheScreen" in it })
    }

    private fun holdTheScreen() = SystemClock.sleep(HOLD)

    /** Years of chats: the screen opens, he can write, and the time it took is on record. */
    @Test fun aLongHistoryOpensAndTheTimeIsRecorded() {
        val words = "A long answer about the apartments near the campus. ".repeat(12)
        val chats = (1..150).map { chat -> ChatSession("c$chat", "Chat $chat", (1..20).map {
            ChatMessage(if (it % 2 == 1) "user" else "assistant", "$it $words", chat * 1_000L + it) }, chat * 1_000L) }
        // The opening is measured once he can write; a window closed before that is not a measure of speed.
        compose.waitUntil(20_000, ::writable)
        compose.waitForIdle()
        assertTrue(ChatHistoryManager.saveSessions(app, chats))
        val sealed = requireNotNull(SecureJson.storedBytes(File(app.filesDir, "chat_sessions.json")))
        val opened = runCatching { MemoryCrypto.open(requireNotNull(DeviceKey.get()), sealed).size }
        assertTrue("${sealed.size} bytes: " + generateSequence(opened.exceptionOrNull()) { it.cause }.joinToString(" < "), opened.isSuccess)
        compose.activityRule.scenario.recreate()
        val from = SystemClock.elapsedRealtime()
        compose.waitUntil(30_000, ::writable)
        assertTrue("opened in ${SystemClock.elapsedRealtime() - from} ms", SystemClock.elapsedRealtime() - from < 10_000)
        leaveAndReturn()
        compose.waitUntil(20_000, ::writable)
        assertEquals(150, ChatHistoryManager.loadSessions(app).size)
        val seen = measured()
        assertTrue("no start on record: $seen", (seen.cold + seen.warm).any { it > 0 })
    }

    /** A real finger on the glass is counted with the time it waited. */
    @Test fun aRealTouchIsCountedWithItsWait() {
        compose.waitUntil(20_000, ::writable)
        val before = measured().touches
        val view = compose.activity.window.decorView
        val at = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
            val touch = MotionEvent.obtain(at, SystemClock.uptimeMillis(), action, view.width / 2f, view.height / 2f, 0)
            instrumentation.sendPointerSync(touch)
            touch.recycle()
        }
        val seen = measured()
        assertTrue("$seen", seen.touches > before)
    }

    /** Android says the phone is short of memory: what can be read again is dropped, nothing of his is. */
    @Test fun aShortageOfMemoryIsCountedAndLosesNothing() {
        assertTrue(ChatHistoryManager.saveSessions(app, listOf(ChatSession("kept", "Kept", listOf(
            ChatMessage("user", "Keep this", 1), ChatMessage("assistant", "Kept", 2)), 2))))
        compose.waitUntil(20_000, ::writable)
        compose.onNode(hasSetTextAction()).performTextReplacement("Half a sentence")
        @Suppress("DEPRECATION")
        instrumentation.runOnMainSync {
            (app as android.app.Application).onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        }
        compose.waitForIdle()
        assertTrue(measured().lowMemory >= 1)
        compose.onNode(hasSetTextAction()).assertExists()
        assertTrue(compose.onAllNodes(androidx.compose.ui.test.hasText("Half a sentence")).fetchSemanticsNodes().isNotEmpty())
        assertEquals("Keep this", ChatHistoryManager.loadSessions(app).single { it.id == "kept" }.messages.first().content)
    }

    /** Android's own counts for this app: they are readable without a permission, and work adds to them. */
    @Test fun thePhoneTellsWhatEagleUsed() {
        val first = PhoneUseReader.read(app)
        assertNotNull("Android gave no counts", first)
        assertTrue("$first", listOf(first!!.cpuMs, first.awakeMs, first.jobs, first.received, first.sent).all { it >= 0 })
        val until = SystemClock.elapsedRealtime() + 1_500
        var spent = 0L
        while (SystemClock.elapsedRealtime() < until) spent += 1
        assertTrue(spent > 0)
        val later = requireNotNull(PhoneUseReader.read(app)).since(first)
        assertTrue("$first then $later", first.cpuMs > 0 && later.cpuMs > 0)
    }

    private companion object { const val HOLD = 2_000L }
}
