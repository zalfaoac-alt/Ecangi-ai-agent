package org.ecangi.agent.e2e

import android.util.Log
import android.view.WindowInsets
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.ChatDraftSessionModel
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class D2Aud01DraftImeRequestSequenceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun privateDraftSurvivesShowHideRequestsThenRecreation() {
        val scenario = compose.activityRule.scenario
        val editor = compose.onNode(hasSetTextAction())
        val ordinary = "Unsent ordinary fixture"
        val hidden = "Unsent private fixture"
        val background = compose.activity.getString(R.string.eagle_chat_background_create)
        val context = compose.activity.applicationContext
        val ime = WindowInsets.Type.ime()

        fun evidence(value: String?): String = when (value) {
            null -> "<missing>"
            "", ordinary, hidden -> "\"$value\""
            else -> "<other:length=${value.length}>"
        }

        // The request and model read share the same main-thread callback. Compose's
        // semantics read records the UI at its normal synchronization boundary.
        fun capture(stage: String, request: ((CleanChatActivity) -> Unit)? = null): Pair<String, String?> {
            lateinit var draft: String
            scenario.onActivity { activity ->
                request?.invoke(activity)
                val model = ViewModelProvider(activity)[ChatDraftSessionModel::class.java]
                draft = model.draftText
                val visible = activity.window.decorView.rootWindowInsets?.isVisible(ime)
                Log.i("EagleDraftSequence", "$stage model=${evidence(draft)} " +
                    "id=${System.identityHashCode(model)} private=${model.temporaryId == model.sessionId} imeVisible=$visible")
            }
            val field = editor.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
            Log.i("EagleDraftSequence", "$stage field=${evidence(field)}")
            return draft to field
        }

        editor.performTextReplacement(ordinary)
        capture("ordinary-before-recreate")
        scenario.recreate()
        assertEquals(ordinary, capture("ordinary-after-recreate").second)
        compose.onNodeWithText(background).assertIsDisplayed()

        compose.onNodeWithText("🕶").performClick()
        compose.onNodeWithText("محادثة مؤقتة").assertIsDisplayed()
        editor.performTextReplacement(hidden)
        val before = capture("private-before-show")
        capture("private-show-requested") { activity -> checkNotNull(activity.window.insetsController).show(ime) }
        capture("private-hide-requested") { activity -> checkNotNull(activity.window.insetsController).hide(ime) }
        scenario.recreate()
        val after = capture("private-after-recreate")
        compose.onNodeWithText("محادثة مؤقتة").assertIsDisplayed()
        assertEquals("Private field before the explicit sequence", hidden, before.second)
        assertEquals("Private field after recreation; model=${evidence(after.first)}", hidden, after.second)
        assertEquals("Private ViewModel after recreation", hidden, after.first)
        compose.onNodeWithText(background).assertDoesNotExist()
        assertFalse(ChatHistoryManager.loadSessions(context).any { row ->
            row.messages.any { hidden in it.content || ordinary in it.content }
        })
    }
}
