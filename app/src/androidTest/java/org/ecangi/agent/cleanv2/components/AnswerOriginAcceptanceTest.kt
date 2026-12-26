package org.ecangi.agent.cleanv2.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Citation
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Mode
import org.ecangi.agent.iaaa.cite.VerificationCodec
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** SRC-05 and SRC-11 on a device: what the owner sees under an answer about where it comes from. No network. */
@RunWith(AndroidJUnit4::class)
class AnswerOriginAcceptanceTest {
    @get:Rule val compose = createComposeRule()
    private val urls = mapOf("a" to "https://one.example/x", "b" to "https://two.example/y")

    private fun show(second: String, private: Boolean) {
        val answer = "The bridge opened in spring [1].\nIt has four lanes [2]."
        val quotes = listOf(Citation(1, "a", "The bridge opened in spring."), Citation(2, second, "It has four lanes."))
        val result = CitedAnswerVerifier.verify(Mode.RESEARCH, true, answer, quotes, { _, _ -> null }).copy(usedPrivate = private)
        // As after a restart: what is drawn is what was stored.
        val stored = requireNotNull(VerificationCodec.decode(VerificationCodec.encode(result)))
        compose.setContent { MaterialTheme { CitedAnswerView(stored, urls) } }
    }

    private val oneSite get() = tr("كل المصادر من موقع واحد")
    private val alsoPrivate get() = tr("فيه أيضاً معلومات خاصة بك، من ذاكرتك أو هاتفك أو تطبيقاتك، لا من مصادر منشورة")

    @Test fun oneSiteAndPrivateMaterialAreSaid() {
        show("a", private = true)
        compose.onNodeWithText(oneSite).assertIsDisplayed()
        compose.onNodeWithText(alsoPrivate).assertIsDisplayed()
    }

    @Test fun twoSitesAndPublicMaterialSayNothingMore() {
        show("b", private = false)
        assertEquals(0, compose.onAllNodesWithText(oneSite).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(alsoPrivate).fetchSemanticsNodes().size)
    }
}
