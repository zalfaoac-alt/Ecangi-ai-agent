package org.ecangi.agent.e2e

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.TextSize
import org.ecangi.agent.cleanv2.components.*
import org.ecangi.agent.cleanv2.voice.voiceDialog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ACC-01, 02, 05, 06, 08, 10: every screen is walked the way a screen reader walks it, at the largest letters and from
 * the right. Each thing that can be touched has a name, and room for a finger.
 */
@RunWith(AndroidJUnit4::class)
class ScreenReaderAcceptanceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    @After fun asItWas() = compose.runOnUiThread { TextSize.set(app, 1f) }

    private val question = ChatMessage("user", "ما الفرق بين العقدين؟", 1L)
    private val answer = ChatMessage("assistant", "# الفرق\n\nالأول **سنوي** والثاني شهري.\n\n- الثمن\n- المدة\n\n| أ | ب |\n|---|---|\n| 1 | 2 |", 2L)
    private val pie = ChartSpec.parse("""{"title":"Budget","type":"pie","labels":["Rent","Food"],"values":[60,40]}""")

    private val screens: List<Pair<String, @Composable () -> Unit>> = listOf(
        "home" to { ChatEmptyState({}, false, showSavedTasks = false) { } },
        "messages" to { Column { ChatMessageItem(question, onEdit = {}); ChatMessageItem(answer, onRegenerate = {}) } },
        "input" to { ChatInputBar("نص", {}, false, {}, {}, {}, {}) },
        "input while answering" to { ChatInputBar("", {}, true, {}, {}, {}, {}) },
        "top bar" to { ChatTopBar({}, {}) },
        "drawer" to { EagleDrawerContent(false, {}) { } },
        "settings" to { settingsScreen { } },
        "keys" to { serviceKeysDialog { } },
        "history" to { HistoryDialog(listOf(ChatSession("a", "عقد", listOf(question, answer), 2L)), { _, _ -> }, {}) },
        "share" to { shareChatDialog(ChatSession("a", "عقد", listOf(question, answer), 2L)) { } },
        "find" to { chatFindBar(listOf(question, answer), {}) { } },
        "notices" to { noticeSettingsDialog { } },
        "voice" to { voiceDialog { } },
        "accounts" to { accountsDialog("ar") { } },
        "recovery" to { recoveryScreen { } },
        "deep memory" to { DeepMemoryScreen { } },
        "learning" to { learningScreen { } },
        "proposals" to { ProposalsScreen { } },
        "tools" to { McpToolsScreen { } },
        "modules" to { ModulesScreen { } },
        "tasks" to { LongTasksDialog { } },
        "health" to { HealthDialog { } },
        "files" to { FilePageHolder() },
        "chart" to { pie?.let { chartView(it) } }
    )

    @Composable private fun FilePageHolder() = Column(Modifier.verticalScroll(rememberScrollState())) {
        AttachmentThumb("report.pdf", 64, {}); OutputFileCard("missing.docx")
    }

    private val touchable = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)

    private fun name(node: SemanticsNode): String = listOfNotNull(
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
        node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
        node.config.getOrNull(SemanticsProperties.EditableText)?.text).joinToString(" ").trim()

    @Test fun everythingThatCanBeTouchedHasANameAndRoomForAFinger() {
        compose.runOnUiThread { TextSize.set(app, TextSize.LEVELS.last()) }
        val shown = mutableStateOf(0)
        compose.setContent { EagleVisualTheme { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            key(shown.value) { screens[shown.value].second() }
        } } }
        val faults = ArrayList<String>()
        val hidden = ArrayList<String>()
        var touched = 0
        screens.forEachIndexed { index, (title, _) ->
            shown.value = index
            compose.waitForIdle()
            val least = TOUCH_SIZE * compose.density.density - 1f
            repeat(compose.onAllNodes(touchable).fetchSemanticsNodes().size) { at ->
                val one = compose.onAllNodes(touchable)[at]
                runCatching { one.performScrollTo() }   // a thing that is not in a moving list stays where it is
                val node = one.fetchSemanticsNode()
                touched++
                val said = name(node)
                val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
                if (said.isBlank()) faults += "$title: no name for [$tag] at ${node.boundsInRoot}"
                val whole = node.boundsInRoot.width >= node.size.width - 1f && node.boundsInRoot.height >= node.size.height - 1f
                if (!whole) hidden += "$title: $said"
                else if (node.touchBoundsInRoot.width < least || node.touchBoundsInRoot.height < least)
                    faults += "$title: small [$said] ${node.size} touch ${node.touchBoundsInRoot.size}"
            }
            EmulatorEvidence.capture("reader_" + title.replace(' ', '_'))
        }
        assertTrue("walked $touched, not wholly seen: $hidden", touched > 100 && hidden.size < touched / 10)
        assertEquals(faults.joinToString("\n"), 0, faults.size)
    }

    /** ACC-10: what stands lower or later on the screen is never read before what stands above it. */
    @Test fun everyScreenIsReadFromTheTopDown() {
        val shown = mutableStateOf(0)
        compose.setContent { EagleVisualTheme { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            key(shown.value) { screens[shown.value].second() }
        } } }
        val faults = ArrayList<String>()
        var pairs = 0
        screens.forEachIndexed { index, (title, _) ->
            shown.value = index
            compose.waitForIdle()
            val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
            fun walk(node: SemanticsNode) {
                val said = node.children.filter { name(it).isNotBlank() && it.size.height > 0 }
                said.zipWithNext().forEach { (first, second) ->
                    pairs++
                    // A switch beside a block of text is its neighbour, not a line of that block.
                    val sameColumn = second.positionInRoot.x < first.positionInRoot.x + first.size.width &&
                        first.positionInRoot.x < second.positionInRoot.x + second.size.width
                    val above = sameColumn &&
                        second.positionInRoot.y + second.size.height <= first.positionInRoot.y + 1f
                    val row = second.positionInRoot.y < first.positionInRoot.y + first.size.height &&
                        first.positionInRoot.y < second.positionInRoot.y + second.size.height
                    val backwards = row && second.positionInRoot.x >= first.positionInRoot.x + first.size.width - 1f
                    if (above || backwards) faults += "$title: [${name(first)}] before [${name(second)}]"
                }
                node.children.forEach(::walk)
            }
            roots.forEach(::walk)
        }
        assertTrue("compared $pairs", pairs > 60)
        assertEquals(faults.joinToString("\n"), 0, faults.size)
    }

    @Test fun hisQuestionsAreHeadingsAndSayWhoseTheyAre() {
        compose.setContent { EagleVisualTheme { Column { ChatMessageItem(question); ChatMessageItem(answer) } } }
        val node = compose.onNodeWithText(question.content, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(SemanticsProperties.Heading in node.config && SemanticsProperties.StateDescription in node.config)
    }
}
