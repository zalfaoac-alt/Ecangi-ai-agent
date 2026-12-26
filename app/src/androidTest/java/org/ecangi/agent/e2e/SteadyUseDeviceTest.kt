package org.ecangi.agent.e2e

import android.os.Debug
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** REL-13, 14, 18, 19, 20: many turns in a row, many writers at once, and requests nobody waits for any more. */
@RunWith(AndroidJUnit4::class)
class SteadyUseDeviceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    private fun icon(name: String) = compose.onNode(hasContentDescription(name) and hasClickAction())
    private fun has(name: String) = compose.onAllNodes(hasContentDescription(name) and hasClickAction())
        .fetchSemanticsNodes().isNotEmpty()
    private fun press(name: String) = icon(name).performSemanticsAction(SemanticsActions.OnClick) { it() }
    private fun stored() = ChatHistoryManager.loadSessions(app)
    private fun write(text: String) = compose.onNode(hasSetTextAction()).performTextReplacement(text)

    /** The same wait; when it ends in vain it says what the screen, the store and the workers were doing. */
    private fun until(what: String, done: () -> Boolean) = try { compose.waitUntil(45_000, done) } catch (e: ComposeTimeoutException) {
        val kept = stored().joinToString { s -> "${s.messages.size}:" + s.messages.takeLast(2).map { it.role + "=" + it.content.take(60) } }
        val seen = compose.onAllNodes(isRoot()).fetchSemanticsNodes().flatMap(::words).takeLast(14)
        val busy = Thread.getAllStackTraces().values.map { stack -> stack.filter { "org.ecangi" in it.className }.take(4) }
            .filter { it.isNotEmpty() }.map { frames -> frames.joinToString("<") { it.fileName + ":" + it.lineNumber } }
        throw AssertionError("$what; stored $kept; screen $seen; working $busy", e)
    }

    private fun words(node: SemanticsNode): List<String> = (node.config.getOrNull(SemanticsProperties.Text).orEmpty()
        .map { it.text.take(60) } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()) +
        node.children.flatMap(::words)

    private fun memory(): Long {
        repeat(3) { Runtime.getRuntime().gc(); System.runFinalization(); SystemClock.sleep(80) }
        return Runtime.getRuntime().run { totalMemory() - freeMemory() } + Debug.getNativeHeapAllocatedSize()
    }

    /** One long chat for as long as [LENGTH]: every turn is kept once, memory settles, and turns do not slow down. */
    @Test fun aLongStretchOfTurnsStaysWholeAndDoesNotSlowDown() {
        useFake(FakeModelProvider.Mode.PLAIN_PROSE)
        val took = ArrayList<Long>()
        var early = 0L
        val end = SystemClock.elapsedRealtime() + LENGTH
        while ((SystemClock.elapsedRealtime() < end && took.size < MOST) || took.size < LEAST) {
            val turn = took.size + 1
            val from = SystemClock.elapsedRealtime()
            write("Question number $turn")
            press("Send")
            until("turn $turn was not kept") { stored().firstOrNull()?.messages?.size == turn * 2 }
            until("turn $turn did not end") { !has("Stop response") }
            took += SystemClock.elapsedRealtime() - from
            if (turn == WARM) early = memory()
        }
        val grown = memory() - early
        val messages = stored().single().messages
        assertEquals((1..took.size).map { "Question number $it" }, messages.filter { it.role == "user" }.map { it.content })
        val first = took.drop(2).take(took.size / 3).sorted().let { it[it.size / 2] }
        val last = took.takeLast(took.size / 3).sorted().let { it[it.size / 2] }
        val said = "${took.size} turns, median $first ms then $last ms, memory grew ${grown / 1024} KB"
        android.util.Log.i("EagleSteadyUse", said)
        assertTrue(said, grown < 48L * 1024 * 1024)
        assertTrue(said, last <= first * 2 + 1_000)
    }

    /** Pressed twice in the same moment: one request, one answer. */
    @Test fun aDoublePressSendsOnce() {
        useFake(FakeModelProvider.Mode.PLAIN_PROSE)
        write("Only once")
        icon("Send").performSemanticsAction(SemanticsActions.OnClick) { it(); it() }
        compose.waitUntil(45_000) { stored().firstOrNull()?.messages?.size == 2 }
        SystemClock.sleep(1_000)
        assertEquals(listOf("user", "assistant"), stored().single().messages.map { it.role })
    }

    /** What he stopped does not come back behind the next request. */
    @Test fun afterStopTheNextRequestIsAnsweredAloneAndOnce() {
        useFake(FakeModelProvider.Mode.WAIT_FOR_STOP)
        write("Stopped question")
        press("Send")
        compose.waitUntil(20_000) { has("Stop response") }
        press("Stop response")
        compose.waitUntil(20_000) { has("Send") || !has("Stop response") }
        useFake(FakeModelProvider.Mode.PLAIN_PROSE)
        write("Second question")
        press("Send")
        compose.waitUntil(45_000) { stored().any { s -> s.messages.any { "Hello there" in it.content } } }
        SystemClock.sleep(1_000)
        val messages = stored().flatMap { it.messages }
        assertEquals(1, messages.count { "Hello there" in it.content })
        assertEquals(1, messages.count { it.content == "Second question" })
    }

    /** Eight writers at once on the real encrypted store: every chat is there afterwards. */
    @Test fun chatsSavedAtTheSameMomentAreAllKept() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val saved = pool.invokeAll((1..40).map { n -> Callable {
                ChatHistoryManager.saveSessions(app, listOf(ChatSession("p$n", "Parallel $n",
                    listOf(ChatMessage("user", "From writer $n", n.toLong())), n.toLong())))
            } }).map { it.get() }
            assertTrue(saved.all { it })
        } finally { pool.shutdownNow() }
        assertEquals((1..40).map { "p$it" }.toSet(), stored().map { it.id }.toSet())
    }

    /** However often Eagle asks to look at the waiting tasks, one look waits. */
    @Test fun looksAtTheTasksDoNotPileUp() {
        val work = WorkManager.getInstance(app)
        repeat(30) { ExecutionTasks.scheduleLater(app) }
        val looks = work.getWorkInfosForUniqueWork(ExecutionTasks.LOOK).get().filter { !it.state.isFinished }
        assertEquals("$looks", 1, looks.size)
        assertEquals(WorkInfo.State.ENQUEUED, looks.single().state)
        // What he approves runs beside the waiting look, not a quarter of an hour behind it.
        ExecutionTasks.run(app)
        val end = SystemClock.elapsedRealtime() + 30_000
        while (work.getWorkInfosForUniqueWork(ExecutionTasks.WORK).get().none { it.state == WorkInfo.State.SUCCEEDED }) {
            assertTrue("the run waited", SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(200)
        }
    }

    private companion object {
        const val LENGTH = 75_000L
        const val MOST = 90
        const val LEAST = 12
        const val WARM = 8
    }
}
