package org.ecangi.agent.cleanv2.components

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.cleanv2.tr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Area VIS of the 462 standards, on a device: what is really drawn and what really answers his finger. */
@RunWith(AndroidJUnit4::class)
class VisualBlocksAcceptanceTest {
    @get:Rule val compose = createComposeRule()
    private var said = ""

    private fun show(markdown: String) = compose.setContent {
        MaterialTheme { CompositionLocalProvider(LocalMessageBox provides { said = it }) {
            Column(Modifier.verticalScroll(rememberScrollState())) { RichMarkdown(markdown) }
        } }
    }

    private fun block(language: String, json: String) = "```$language\n$json\n```"

    private fun middle(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x

    /** VIS-02, 17, 18, 19: in an Arabic answer the tall bar stands over its own label, on the left. */
    @Test fun everyBarStandsOverItsOwnLabelInAnArabicAnswer() {
        show("هذه المبيعات بالأرقام:\n\n" + block("chart", """{"type":"bar","title":"المبيعات","labels":["كانون","شباط"],
            "values":[10,100],"unit":"دولار","source":"الفواتير"}"""))
        val chart = compose.onNodeWithTag("eagle-chart")
        val picture = chart.captureToImage().toPixelMap()
        val left = chart.fetchSemanticsNode().boundsInRoot.left
        val blue = HashMap<Int, Int>()
        val primary = androidx.compose.material3.lightColorScheme().primary
        for (x in 0 until picture.width) for (y in 0 until picture.height)
            if (close(picture[x, y], primary)) blue.merge(x, 1, Int::plus)
        val highest = blue.values.max()
        val tall = blue.filterValues { it > highest * 0.9 }.keys.average() + left
        assertTrue("$tall ${middle("شباط")} ${middle("كانون")}",
            Math.abs(tall - middle("شباط")) < Math.abs(tall - middle("كانون")) / 3)
        compose.onNodeWithText("دولار · الفواتير", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("المبيعات. كانون: 10. شباط: 100. دولار · الفواتير").assertIsDisplayed()
    }

    private fun close(a: Color, b: Color) =
        Math.abs(a.red - b.red) + Math.abs(a.green - b.green) + Math.abs(a.blue - b.blue) < 0.06f

    /** VIS-03, 04, 07, 08, 09, 05, 06, 10: each is drawn as itself, never as code. */
    @Test fun everyKindIsDrawnAndNoCodeIsSeen() {
        var shown by mutableStateOf("")
        compose.setContent { MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) { RichMarkdown(shown) } } }
        listOf(
            "2026" to block("chart", """{"type":"line","title":"Growth","labels":["Jan","Feb"],"series":[{"name":"2025","values":[1,2]},{"name":"2026","values":[3,4]}]}"""),
            "Rent: 3 (75.0%)" to block("chart", """{"type":"pie","title":"Costs","labels":["Rent","Food"],"values":[3,1]}"""),
            "Paid?" to block("diagram", """{"title":"Order","nodes":[{"id":"a","text":"Receive"},{"id":"b","text":"Paid?","type":"decision"}],"edges":[{"from":"a","to":"b"}]}"""),
            "Departure" to block("timeline", """{"title":"Trip","events":[{"when":"May 3","what":"Departure"}]}"""),
            "USD" to block("cards", """{"title":"Facts","cards":[{"label":"Total","value":"75","note":"USD"}]}"""),
            "Hamra" to block("places", """{"title":"Map","places":[{"name":"Office","address":"Hamra"}]}""")
        ).forEach { (words, code) ->
            compose.runOnIdle { shown = code }
            compose.onNodeWithText(words, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            assertEquals(words, 0, compose.onAllNodesWithText("{", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }

    /** VIS-13: his number, Eagle's arithmetic. VIS-12: the form goes only to the message box. */
    @Test fun theCalculatorAndTheFormAnswerHim() {
        show(block("calculator", """{"title":"Price","inputs":[{"name":"p","label":"Net","value":"100"}],"results":[{"label":"With tax","formula":"p*1.11"}]}""") +
            "\n\n" + block("form", """{"title":"Booking","fields":[{"label":"City","type":"choice","options":["Beirut","Paris"]}]}"""))
        compose.onNodeWithText("111", useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("100")).performTextReplacement("200")
        compose.onNodeWithText("222", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Paris").performScrollTo().performClick()
        compose.onNodeWithText(tr("ضعها في خانة الرسالة")).performScrollTo().performClick()
        compose.runOnIdle { assertEquals("Booking\nCity: Paris", said) }
    }

    /** VIS-20: many bars stay readable; the chart moves sideways instead of squeezing its numbers. */
    @Test fun aLongChartMovesSideways() {
        val numbers = (1..24).toList()
        show(block("chart", """{"title":"Hours","labels":[${numbers.joinToString(",") { "\"h$it\"" }}],"values":[$numbers]}""".replace("[[", "[").replace("]]", "]")))
        compose.onNodeWithText("h24", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
    }
}
