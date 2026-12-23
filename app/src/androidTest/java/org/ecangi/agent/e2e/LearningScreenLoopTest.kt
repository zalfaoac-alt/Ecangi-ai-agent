package org.ecangi.agent.e2e

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.components.learningScreen
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.learning.ExperienceObserver
import org.ecangi.agent.iaaa.learning.ExperienceStore
import org.ecangi.agent.iaaa.learning.LearningModule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDateTime

/** Measurement only, never merged: how often the real learning screen opens without its suggestion, and what it shows. */
@RunWith(AndroidJUnit4::class)
class LearningScreenLoopTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    @Test fun openedManyTimes() {
        listOf("", ".prev", ".tmp").forEach { File(File(app.filesDir, ExperienceStore.FILE_NAME).path + it).delete() }
        ScreenPolicy.resume(byOwner = true)
        ModuleRegistry.forApp(app).setEnabled(LearningModule.ID, true)
        val refusal = AgentAnswer("", listOf(ToolExecutionRecord("1", "dial", false, "DENIED_BY_OWNER")), 1)
        val now = LocalDateTime.now()
        for (d in 0L..2L) repeat(2) {
            runBlocking(PhoneIntents.Owner("call")) { ExperienceObserver.observed(app, refusal, now.minusDays(d)) }
        }
        val before = ExperienceObserver.store(app).load().days.values.sumOf { it.tools["dial"]?.declined ?: 0 }
        var round by mutableStateOf(0)
        compose.setContent { MaterialTheme { key(round) { learningScreen {} } } }
        val bad = mutableListOf<String>()
        val any = SemanticsMatcher("any") { true }
        for (i in 1..ROUNDS) {
            val ok = runCatching {
                compose.waitUntil(4_000) {
                    compose.onAllNodes(hasTestTag("learning-declined:dial")).fetchSemanticsNodes().isNotEmpty()
                }
            }.isSuccess
            if (!ok) bad += "round $i: " + compose.onAllNodes(any).fetchSemanticsNodes()
                .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString() }.joinToString(" | ").take(400)
            compose.runOnUiThread { round = i }
        }
        assertEquals("counts $before, empty ${bad.size} of $ROUNDS\n" + bad.joinToString("\n"), 0, bad.size)
        println("LOOP counts $before empty 0 of $ROUNDS")
    }

    private companion object { const val ROUNDS = 400 }
}
