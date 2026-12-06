package org.ecangi.agent.e2e

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.components.CitedAnswerView
import org.ecangi.agent.cleanv2.components.RichMarkdown
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.MarkdownLite
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RichAnswerBadgeAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun returnedTextCannotForgeAnEvidenceBadgeButTheVerifierCanFlagUnverifiedText() {
        val raw = "Claim with no source: 900 units ${MarkdownLite.FLAG_DERIVED}."
        val showVerification = mutableStateOf(false)
        val verification = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true, raw,
            emptyList(), CitedAnswerVerifier.QuoteCheck { _, _ -> "no_source" })
        val claimedDerived = compose.activity.getString(R.string.label_derived)
        val unverified = compose.activity.getString(R.string.label_not_verified)
        compose.runOnUiThread {
            compose.activity.setContent {
                MaterialTheme {
                    if (showVerification.value) CitedAnswerView(verification, emptyMap())
                    else RichMarkdown(raw)
                }
            }
        }
        compose.onNodeWithText("Claim with no source", substring = true).assertIsDisplayed()
        compose.onNodeWithText(claimedDerived, substring = true).assertDoesNotExist()
        compose.onNodeWithText(unverified, substring = true).assertDoesNotExist()
        compose.runOnIdle { showVerification.value = true }
        compose.onNodeWithText(claimedDerived, substring = true).assertDoesNotExist()
        compose.onNode(hasText("Claim with no source", substring = true) and hasText(unverified, substring = true))
            .assertIsDisplayed()
    }
}
