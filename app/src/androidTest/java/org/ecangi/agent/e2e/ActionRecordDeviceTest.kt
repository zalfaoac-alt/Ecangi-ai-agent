package org.ecangi.agent.e2e

import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.actions.ActionEntry
import org.ecangi.agent.iaaa.actions.ActionLog
import org.ecangi.agent.iaaa.actions.ActionUndo
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** ACT-13, 15, 16: a real reminder asked for in the chat is in the record with its time and source, and is taken back. */
@RunWith(AndroidJUnit4::class)
class ActionRecordDeviceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val name = "Water the plants ${SystemClock.elapsedRealtime() % 100_000}"

    @Before fun everythingOn() {
        val registry = ModuleRegistry.forApp(app)
        registry.rows.value.forEach { registry.setEnabled(it.id, true, confirmed = true) }
    }

    /** The model of this turn orders one tool, then answers. */
    private fun ask(words: String, tool: String, arguments: JSONObject) {
        val before = ChatHistoryManager.loadSessions(app).sumOf { it.messages.size }
        var ordered = false
        ModelProviderFactory.modelOverride = {
            object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    val first = tools.length() > 0 && !ordered
                    if (first) ordered = true
                    return if (first) ModelTurn(null, listOf(NativeToolCall("call-1", tool, arguments.toString())))
                        else ModelTurn("Hello there")
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextReplacement(words)
        compose.onNode(hasContentDescription("Send") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitUntil(45_000) { ChatHistoryManager.loadSessions(app).sumOf { it.messages.size } >= before + 2 }
    }

    private fun reminder() = ScheduledWorker.store(app).all().single { it.text == name }
    private fun line(tool: String) = ActionLog.current!!.all().first { it.tool == tool }
    private fun remind() {
        ask("Remind me in 90 minutes to water the plants", "remind_at", JSONObject().put("in_minutes", 90).put("text", name))
        compose.waitUntil(10_000) { ActionLog.current!!.all().any { it.tool == "remind_at" && reminder().id in it.undo } }
    }

    @Test fun whatHeAskedForIsRecordedAndTakenBackFromTheChat() {
        val began = System.currentTimeMillis()
        remind()
        assertTrue(reminder().enabled)
        val entry = line("remind_at")
        assertTrue("$entry", entry.at in began..System.currentTimeMillis())
        assertEquals(ActionEntry.Source.HIS_MESSAGE, entry.source)
        assertEquals(ActionEntry.End.VERIFIED, entry.end)
        assertFalse("the record holds no content", "plants" in entry.toString())

        ask("Undo that", ActionUndo.TOOL, JSONObject())
        assertFalse("still on after the undo", reminder().enabled)
        assertTrue(line("remind_at").undone >= entry.at)
    }

    @Test fun heTakesItBackFromTheRecordOfActions() {
        remind()
        compose.onNodeWithTag("eagle-menu").performClick()
        compose.onNodeWithTag("drawer-settings").performClick()
        compose.onNodeWithTag("settings-modules").performScrollTo().performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithText(tr("سجل الإجراءات")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(tr("سجل الإجراءات")).performScrollTo().performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("action-undo").fetchSemanticsNodes().isNotEmpty() }
        EmulatorEvidence.capture("action_record_before_undo")
        compose.onAllNodesWithTag("action-undo").onFirst().performScrollTo().performClick()
        compose.waitUntil(20_000) { !reminder().enabled }
        compose.waitUntil(20_000) { compose.onAllNodesWithText(tr("تم التراجع عنه"), substring = true).fetchSemanticsNodes().isNotEmpty() }
        EmulatorEvidence.capture("action_record_after_undo")
        assertTrue(line("remind_at").undone > 0)
    }
}
