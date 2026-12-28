package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.cleanv2.voice.VoiceText
import org.ecangi.agent.cleanv2.voice.readAloudButton
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AccessibilityActionLabelsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun historyCardExposesItsOpenActionAndButtonRole() {
        val fixture = ChatSession("fixture", "Synthetic conversation", emptyList(), 1)
        compose.setContent {
            MaterialTheme { HistoryDialog(listOf(fixture), { _, _ -> }, {}) }
        }
        val node = compose.onNodeWithTag("eagle-history-card")
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        assertEquals(tr("فتح المحادثة"), node.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
    }

    @Test fun pressableFileControlExposesItsActionAndButtonRole() {
        compose.setContent {
            MaterialTheme { Box(Modifier.testTag("file-fixture").pressable(label = tr("فتح الملف")) {}) }
        }
        val node = compose.onNodeWithTag("file-fixture")
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        assertEquals(tr("فتح الملف"), node.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
    }

    @Test fun speakerHasDescriptiveLongPressAsWellAsClick() {
        val lang = AppLanguage.current(InstrumentationRegistry.getInstrumentation().targetContext)
        compose.setContent { MaterialTheme { readAloudButton("fixture", "Synthetic answer") } }
        val node = compose.onNodeWithTag("eagle-read-aloud")
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val config = node.fetchSemanticsNode().config
        assertEquals(VoiceText.text(VoiceText.Key.READ, lang), config[SemanticsActions.OnClick].label)
        assertEquals(VoiceText.text(VoiceText.Key.SPEED, lang), config[SemanticsActions.OnLongClick].label)
    }
    @Test fun noticeSoundControlExposesTheNoticeTypeAndCurrentChoice() {
        val kind = org.ecangi.agent.iaaa.notice.NoticeKind.REMINDER
        compose.setContent { MaterialTheme { noticeSettingsDialog {} } }
        val config = compose.onNodeWithTag("eagle-notice-" + kind.name).fetchSemanticsNode().config
        org.junit.Assert.assertTrue(config[SemanticsProperties.ContentDescription].any { kind.label in it })
    }
}
