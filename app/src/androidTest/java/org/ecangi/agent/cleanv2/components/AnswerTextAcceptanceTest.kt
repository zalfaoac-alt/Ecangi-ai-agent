package org.ecangi.agent.cleanv2.components

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.tr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Area TXT of the 462 standards, on a device: what is really drawn, pressed and copied. No network. */
@RunWith(AndroidJUnit4::class)
class AnswerTextAcceptanceTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun show(markdown: String) = compose.setContent {
        MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) { RichMarkdown(markdown) } }
    }

    private fun node(text: String) = compose.onNodeWithText(text, substring = true)

    private fun drawn(node: SemanticsNodeInteraction): AnnotatedString =
        node.fetchSemanticsNode().config[SemanticsProperties.Text].first()

    private fun layout(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        compose.runOnIdle { action.action?.invoke(results) }
        return results.single()
    }

    private fun stylesOf(word: String) = drawn(node(word)).let { text ->
        val at = text.text.indexOf(word)
        text.spanStyles.filter { it.start <= at && it.end >= at + word.length }.map { it.item }
    }

    private fun noSigns(vararg signs: String) =
        signs.forEach { compose.onNodeWithText(it, substring = true).assertDoesNotExist() }

    private fun clip() = app.getSystemService(ClipboardManager::class.java)

    @Test fun headingsHaveTheirOwnSizesAndAreHeadingsForAScreenReader() {      // TXT-02
        show("# First\n\n## Second\n\n### Third\n\n#### Fourth\n\nplain body")
        val sizes = listOf("First", "Second", "Third", "Fourth").map { layout(node(it)).layoutInput.style.fontSize.value }
        assertEquals(sizes.sortedDescending(), sizes)
        assertEquals(sizes.size, sizes.toSet().size)
        listOf("First", "Fourth").forEach {
            assertTrue(node(it).fetchSemanticsNode().config.contains(SemanticsProperties.Heading))
        }
        noSigns("#")
    }

    @Test fun eachInlineLookIsDrawnWithoutItsSigns() {                         // TXT-03, 04, 05, 06, 20
        show("**heavy** then *slanted* then <u>lined</u> then ~~struck~~ then ***both*** then 5 \\* 3")
        assertTrue(stylesOf("heavy").any { it.fontWeight == FontWeight.Bold })
        assertTrue(stylesOf("slanted").any { it.fontStyle == FontStyle.Italic })
        assertTrue(stylesOf("lined").any { it.textDecoration == TextDecoration.Underline })
        assertTrue(stylesOf("struck").any { it.textDecoration == TextDecoration.LineThrough })
        assertTrue(stylesOf("both").let { s -> s.any { it.fontWeight == FontWeight.Bold } && s.any { it.fontStyle == FontStyle.Italic } })
        node("5 * 3").assertIsDisplayed()
        noSigns("**", "~~", "<u>", "\\")
    }

    @Test fun listsNumberIndentAndNest() {                                     // TXT-07, 08, 09
        show("1. one\n  1. inner\n2. two\n\n- dot\n  - circle\n    - square")
        listOf("2.", "•", "◦", "▪").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        fun left(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.left
        assertTrue(left("inner") > left("one"))
        assertTrue(left("circle") > left("dot") && left("square") > left("circle"))
    }

    @Test fun quotationRuleAndTableAreDrawn() {                                // TXT-10, 11, 16
        show("> quoted words\n\n---\n\nA | B\n---|---\ncell one | cell two")
        node("quoted words").assertIsDisplayed()
        compose.onNodeWithTag("eagle-answer-rule").assertExists()
        node("cell two").assertExists()
        noSigns(">", "---", "|")
    }

    @Test fun aLinkOpensAndADoubtfulOneAsksFirst() {                           // TXT-12
        val opened = mutableListOf<String>()
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides object : UriHandler { override fun openUri(uri: String) { opened += uri } }) {
                MaterialTheme { Column { RichMarkdown("[safe page](https://a.example/x)\n\n[old page](http://b.example)") } }
            }
        }
        val link = drawn(node("safe page")).run { getLinkAnnotations(0, length).single().item }
        assertEquals("https://a.example/x", (link as LinkAnnotation.Url).url)
        node("safe page").performClick()
        compose.runOnIdle { assertEquals(listOf("https://a.example/x"), opened) }
        node("old page").performClick()
        compose.runOnIdle { assertEquals(1, opened.size) }
        compose.onNodeWithText(tr("افتحه")).performClick()
        compose.runOnIdle { assertEquals("http://b.example", opened.last()) }
    }

    @Test fun codeIsColouredAndItsOwnButtonCopiesOnlyIt() {                    // TXT-13, 14, 23
        val code = "val answer = 42 // note"
        show("before\n\n```kotlin\n$code\n```\n\nafter")
        node("kotlin").assertExists()
        assertTrue(drawn(node(code)).spanStyles.map { it.item.color }.toSet().size >= 3)
        assertEquals(FontFamily.Monospace, layout(node(code)).layoutInput.style.fontFamily)
        compose.onNodeWithContentDescription(CodeBlockView.copy(AppLanguage.current(app))).performClick()
        compose.waitUntil(5_000L) { clip().primaryClip?.getItemAt(0)?.text?.toString() == code }
        noSigns("```")
    }

    @Test fun aFormulaIsReadable() {                                           // TXT-15
        show("\$\$\\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}\$\$")
        node("(-b ± √(b² - 4ac))/(2a)").assertIsDisplayed()
        noSigns("$", "\\frac")
    }

    @Test fun aChecklistItemCanBeTicked() {                                    // TXT-17
        show("- [ ] buy oil")
        val item = compose.onNode(isToggleable())
        item.assertIsOff().performClick()
        item.assertIsOn()
        node("☑ buy oil").assertIsDisplayed()
    }

    @Test fun nothingLeavesTheScreen() {                                       // TXT-18, 19
        val long = "كلمة طويلة ".repeat(60).trim()
        val word = "x".repeat(400)
        show("$long\n\n- $long\n\n$word\n\n```\n$word\n```\n\n| a | b | c | d |\n|---|---|---|---|\n| $long | $long | $long | $long |")
        val width = compose.onRoot().fetchSemanticsNode().size.width
        // The table and the code scroll sideways inside their own frame; everything else must wrap to the screen.
        listOf(long, word).forEach { wanted ->
            val first = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(AnnotatedString(wanted))))[0]
            layout(first).let {
                assertTrue(it.lineCount > 1 && it.size.width <= width)
                assertFalse(it.hasVisualOverflow)
            }
        }
        val sideways = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
        compose.onAllNodes(sideways).fetchSemanticsNodes().let { frames ->
            assertTrue(frames.isNotEmpty())
            frames.forEach { assertTrue(it.positionInRoot.x >= 0f && it.positionInRoot.x + it.size.width <= width + 1f) }
        }
        compose.onAllNodesWithText(app.getString(org.ecangi.agent.R.string.table_scroll_hint)).fetchSemanticsNodes()
            .let { assertEquals(1, it.size) }
    }

    @Test fun selectedWordsCanBeCopied() {                                     // TXT-21
        var copy: (() -> Unit)? = null
        val toolbar = object : TextToolbar {
            override val status = TextToolbarStatus.Hidden
            override fun hide() = Unit
            override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?,
                                  onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) { copy = onCopyRequested }
        }
        compose.setContent { CompositionLocalProvider(LocalTextToolbar provides toolbar) {
            MaterialTheme { Column { RichMarkdown("Selectable") } } } }
        node("Selectable").performTouchInput { longClick() }
        compose.waitUntil(5_000L) { copy != null }
        compose.runOnIdle { copy?.invoke() }
        compose.waitUntil(5_000L) { clip().primaryClip?.getItemAt(0)?.text?.toString() == "Selectable" }
    }

    @Test fun theWholeAnswerIsCopiedInPlainWordsAndWithItsForm() {             // TXT-22, 24
        compose.setContent { MaterialTheme {
            ChatMessageItem(ChatMessage("assistant", "# Title\n\n**heavy** word\n\n- item"), showTimestamp = false)
        } }
        compose.onNodeWithContentDescription(tr("نسخ")).performClick()
        compose.waitUntil(5_000L) { clip().primaryClip?.getItemAt(0)?.htmlText != null }
        val item = requireNotNull(clip().primaryClip).getItemAt(0)
        assertEquals("Title\n\nheavy word\n\n• item", item.text.toString())
        assertTrue(item.htmlText.contains("<h1>Title</h1>") && item.htmlText.contains("<b>heavy</b>"))
    }

    @Test fun aVeryLongAnswerIsDrawnToItsLastLine() {                          // TXT-25
        show((1..400).joinToString("\n\n") { "Paragraph $it with **bold** words and `code`." } + "\n\nThe very last line")
        node("The very last line").performScrollTo().assertIsDisplayed()
        node("Paragraph 1 with").assertExists()
    }
}
