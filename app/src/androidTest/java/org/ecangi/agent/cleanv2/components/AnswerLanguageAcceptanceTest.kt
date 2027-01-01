package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.e2e.phoneClipboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Area LNG of the 462 standards, on a device: where each letter is really drawn. No network. */
@RunWith(AndroidJUnit4::class)
class AnswerLanguageAcceptanceTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext

    @After fun backToTheStartFormats() = FormatChoice.set(app, Formats.Style())

    private fun show(markdown: String) = compose.setContent { MaterialTheme { Column { RichMarkdown(markdown) } } }

    private fun node(text: String) = compose.onNodeWithText(text, substring = true)

    private fun layout(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        compose.runOnIdle { action.action?.invoke(results) }
        return results.single()
    }

    /** The visible characters of [part] stand from left to right, whatever the direction of the line. */
    private fun assertReadsLeftToRight(part: String) {
        val drawn = layout(node(part))
        val text = drawn.layoutInput.text.text
        val at = text.indexOf(part)
        val lefts = part.indices.filter { !part[it].isWhitespace() }.map { drawn.getBoundingBox(at + it).left }
        assertEquals("$part in $text", lefts.sorted(), lefts)
    }

    @Test fun numbersAndAddressesKeepTheirOrderInsideArabic() {               // LNG-04, 05, 06, 07, 08
        val parts = listOf("+961 3 123 456", "26/12/2026", "9:30 PM", "-20%", "-\$1,250.50", "\$75.20", "15%", "10-35%", "99.5€",
            "sales@oil.example", "https://oil.example/a/2026/")
        show(parts.joinToString("\n\n") { "القيمة هنا $it في السطر" })
        parts.forEach(::assertReadsLeftToRight)
    }

    @Test fun eachParagraphFollowsItsOwnLanguage() {                          // LNG-01, 02, 03, 10
        show("هذه فقرة عربية فيها كلمة Eagle في وسطها\n\nThis is an English paragraph\n\nوهذه فقرة عربية ثانية طويلة قليلاً")
        fun direction(text: String) = layout(node(text)).getParagraphDirection(0)
        assertEquals(ResolvedTextDirection.Rtl, direction("عربية فيها كلمة"))
        assertEquals(ResolvedTextDirection.Ltr, direction("This is an English"))
        assertReadsLeftToRight("Eagle")
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val arabic = node("ثانية").fetchSemanticsNode().boundsInRoot
        assertTrue("an Arabic answer starts at the right edge", root.right - arabic.right < arabic.left - root.left)
    }

    @Test fun anArabicLineWithALongAddressStillStartsAtTheRight() {           // LNG-03, LNG-06
        val line = "القيمة هنا https://oil.example/a/2026/prices-of-the-week في السطر"
        show(line)
        assertEquals(ResolvedTextDirection.Rtl, layout(node("القيمة هنا")).getParagraphDirection(0))
    }

    @Test fun anArabicTableStartsAtTheRightAndAnEnglishOneAtTheLeft() {       // LNG-14
        show("| المادة | السعر |\n|---|---|\n| زيت الزيتون | 75.20 |")
        fun left(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.left
        assertTrue(left("المادة") > left("السعر"))
        assertTrue(left("زيت الزيتون") > left("75.20"))
    }

    @Test fun anEnglishTableStartsAtTheLeft() {
        show("| Item | Price |\n|---|---|\n| Olive oil | 75.20 |")
        fun left(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.left
        assertTrue(left("Item") < left("Price") && left("Olive oil") < left("75.20"))
    }

    @Test fun hisFormatsChangeAnOpenAnswerAtOnce() {                          // LNG-15
        compose.setContent { MaterialTheme { Column {
            formatEntries()
            RichMarkdown("الموعد 9:05 PM والسعر 1,250.50 و`x = 1.5`")
        } } }
        compose.onNodeWithTag("drawer-clock").performClick()
        compose.onNodeWithTag("drawer-numbers").performClick()
        compose.waitForIdle()
        node("21:05").assertExists()
        node("والسعر 1.250,50").assertExists()
        node("x = 1.5").assertExists()
        FormatChoice.load(app)
        compose.runOnIdle { assertEquals(Formats.Clock.TWENTY_FOUR, Formats.style.clock) }
    }

    @Test fun aSelectedNumberIsCopiedWithoutHiddenMarks() {                   // LNG-04
        var copy: (() -> Unit)? = null
        val toolbar = object : TextToolbar {
            override val status = TextToolbarStatus.Hidden
            override fun hide() = Unit
            override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?,
                                  onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) { copy = onCopyRequested }
        }
        compose.setContent { CompositionLocalProvider(LocalTextToolbar provides toolbar) {
            MaterialTheme { Column { RichMarkdown("+96170123456") } } } }
        node("96170123456").performTouchInput { longClick() }
        compose.waitUntil(5_000L) { copy != null }
        val clipboard = phoneClipboard(app)
        compose.runOnIdle { copy?.invoke() }
        compose.waitUntil(5_000L) {
            val said = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
            "96170123456" in said && said.none { it == '\u2066' || it == '\u2069' }
        }
    }
}
