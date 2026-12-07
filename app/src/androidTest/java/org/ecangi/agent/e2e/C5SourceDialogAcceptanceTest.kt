package org.ecangi.agent.e2e

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.components.CitedAnswerView
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated real-composable regression: one marker, two distinct pages and quotes. No provider or chat lifecycle. */
@RunWith(AndroidJUnit4::class)
class C5SourceDialogAcceptanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun eachSourceDialogDisplaysOnlyItsBoundQuoteAndUrl() {
        val first = CitedAnswerVerifier.Citation(1, "a", "First page reports an arrival.")
        val second = CitedAnswerVerifier.Citation(1, "b", "Second page reports an inspection.")
        val result = CitedAnswerVerifier.Result(
            CitedAnswerVerifier.Mode.RESEARCH, emptyList(), mapOf(1 to first), emptyMap(),
            answer = "Read both sources [1].", bound = mapOf(1 to listOf(first, second)))
        val urls = mapOf("a" to "https://a.example/", "b" to "https://b.example/")
        val close = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.action_close)
        compose.setContent { MaterialTheme { CitedAnswerView(result, urls) } }

        compose.onNodeWithText("[1] b.example").assertIsDisplayed().performClick()
        compose.onNodeWithText("[1] Second page reports an inspection.").assertIsDisplayed()
        compose.onNodeWithText("https://b.example/").assertIsDisplayed()
        compose.onNodeWithText("[1] First page reports an arrival.").assertDoesNotExist()
        compose.onNodeWithText(close).performClick()

        compose.onNodeWithText("[1] a.example").assertIsDisplayed().performClick()
        compose.onNodeWithText("[1] First page reports an arrival.").assertIsDisplayed()
        compose.onNodeWithText("https://a.example/").assertIsDisplayed()
        compose.onNodeWithText("[1] Second page reports an inspection.").assertDoesNotExist()
        compose.onNodeWithText(close).performClick()
        compose.onNodeWithText("[1] b.example").assertIsDisplayed()
    }
}
