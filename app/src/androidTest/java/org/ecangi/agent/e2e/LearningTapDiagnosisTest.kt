package org.ecangi.agent.e2e

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.components.learningScreen
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cognitive.Lessons
import org.ecangi.agent.iaaa.learning.*
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File
import java.time.LocalDateTime

/** Diagnosis only, never merged: the same tap many times, saying what was on the screen when it did nothing. */
@RunWith(Parameterized::class)
class LearningTapDiagnosisTest(private val n: Int) : InstrumentationBase() {
    companion object { @JvmStatic @Parameterized.Parameters(name = "{0}") fun runs() = (1..260).map { arrayOf<Any>(it) } }
    @get:Rule(order = 2) val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val memory get() = MemoryProvider.getOrInit { File(app.filesDir, "sovereign_memory.json") }
    private val refusal = AgentAnswer("", listOf(ToolExecutionRecord("1", "dial", false, "DENIED_BY_OWNER")), 1)
    private fun tree() = compose.onAllNodes(isRoot()).fetchSemanticsNodes().joinToString("\n") { r ->
        fun walk(s: androidx.compose.ui.semantics.SemanticsNode): String = "[" + s.config.joinToString { "${it.key.name}=${it.value}" }.take(300) +
            " win=${s.boundsInWindow}]" + s.children.joinToString("") { "\n" + walk(it) }
        walk(r) }
    @Before fun start() {
        org.ecangi.agent.cleanv2.components.TapTrace.lines.clear()
        listOf("", ".prev", ".tmp").forEach { File(app.filesDir, ExperienceStore.FILE_NAME + it).delete() }
        runBlocking {
            memory.recallAll().filter { it.key.startsWith(Lessons.PREFIX) }.forEach { memory.forgetKey(it.key) }
            memory.emptyTrash()
        }
        ScreenPolicy.resume(byOwner = true)
        check(ModuleRegistry.forApp(app).setEnabled(LearningModule.ID, true))
    }
    @Test fun tap() {
        val now = LocalDateTime.now()
        for (d in 0L..2L) repeat(2) { runBlocking(PhoneIntents.Owner("x")) { ExperienceObserver.observed(app, refusal, now.minusDays(d)) } }
        compose.setContent { MaterialTheme { learningScreen {} } }
        try { compose.waitUntil(8_000) { compose.onAllNodes(hasTestTag("learning-declined:dial")).fetchSemanticsNodes().isNotEmpty() } }
        catch (e: Throwable) { throw AssertionError("NOT SHOWN n=$n state=${ExperienceObserver.store(app).load()} trace=${org.ecangi.agent.cleanv2.components.TapTrace.lines}\n${tree()}", e) }
        compose.onNodeWithTag("learning-declined:dial").performScrollTo().assertIsDisplayed()
        val node = compose.onNodeWithTag("approve-declined:dial").performScrollTo()
        val before = tree()
        node.performClick()
        try { compose.waitUntil(6_000) { runBlocking { memory.recallAll().any { it.key.startsWith(Lessons.PREFIX) } } } }
        catch (e: Throwable) { throw AssertionError("TAP LOST n=$n trace=${org.ecangi.agent.cleanv2.components.TapTrace.lines} rulings=${ExperienceObserver.store(app).load().rulings}\nBEFORE\n$before\nAFTER\n${tree()}", e) }
    }
}
