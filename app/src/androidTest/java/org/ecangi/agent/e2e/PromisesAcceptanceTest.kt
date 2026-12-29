package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.components.PromisesPresentation
import org.ecangi.agent.iaaa.composio.ComposioModule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PromisesAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun drawerShowsBothSectionsAndPersistsDoneAndDismiss() {
        val store = PromiseStore(compose.activity.filesDir)
        // Letters only: this ID is also promise text, where a random run of 13 digits is rightly refused as a card number.
        val seed = java.util.UUID.randomUUID().toString().replace("-", "")
            .map { if (it.isDigit()) 'g' + (it - '0') else it }.joinToString("")
        val owed = fixture("${seed}a", PromiseKind.OWED_BY_OWNER).copy(needsReview = true)
        val due = fixture("${seed}b", PromiseKind.OWED_TO_OWNER)
        assertEquals(2, store.merge(listOf(owed, due)))

        compose.onNodeWithTag("eagle-menu").performClick()
        compose.onNodeWithTag("drawer-promises").performScrollTo().performClick()
        compose.onNodeWithTag("promises-screen").assertIsDisplayed()
        compose.waitUntil {
            compose.onAllNodes(hasTestTag("promises-loaded")).fetchSemanticsNodes().isNotEmpty()
        }
        // This fixture is legacy (no mailbox namespace); other acceptance tests can leave
        // verified account rows in the real store. Select the fixture's scope as the owner would.
        val legacy = compose.activity.getString(R.string.promises_legacy_account)
        if (PromisesPresentation.scopes(store.load()).first() != "") {
            compose.onNodeWithTag("promises-account-scope").performClick()
            compose.onNodeWithText(legacy).performClick()
        }
        compose.onNodeWithTag("promises-account-scope").assertTextContains(legacy)
        compose.onNodeWithTag("promises-section-owner").assertIsDisplayed()
        awaitDisplay(owed.id)
        compose.onNodeWithTag("promise-evidence-${owed.id}").assertTextContains(owed.evidenceQuote, substring = true)
        compose.onNodeWithTag("promise-review-${owed.id}").assertIsDisplayed()
        compose.onNodeWithTag("promise-done-${owed.id}").performClick()
        awaitStatus(store, owed.id, PromiseStatus.DONE)
        compose.onNodeWithTag("promise-${owed.id}").assertDoesNotExist()
        compose.onNodeWithTag("promises-section-other").assertIsDisplayed()
        awaitDisplay(due.id)
        compose.onNodeWithTag("promise-review-${due.id}").assertDoesNotExist()
        compose.onNodeWithTag("promise-proposal-${due.id}").assertIsDisplayed()
        compose.onNodeWithTag("promise-evidence-${due.id}").assertTextContains(due.evidenceQuote, substring = true)
        compose.onNodeWithTag("promise-dismiss-${due.id}").performClick()
        awaitStatus(store, due.id, PromiseStatus.DISMISSED)
        compose.onNodeWithTag("promise-${due.id}").assertDoesNotExist()
    }

    @Test fun scanRefusalSurvivesClosingAndReopeningWithoutMakingGmailAvailable() {
        val registry = ModuleRegistry.forApp(compose.activity)
        val wasEnabled = registry.isEnabled(ComposioModule.ID)
        registry.setEnabled(ComposioModule.ID, false, byOwner = false)
        val started = android.os.SystemClock.elapsedRealtime()
        try {
            openPromises()
            compose.waitUntil {
                compose.onAllNodes(hasTestTag("promises-loaded")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("promises-scan").performClick()
            val refusal = compose.activity.getString(R.string.promises_module_unavailable)
            awaitNotice().assertTextContains(refusal)
            compose.onNodeWithTag("promises-close").performClick()
            openPromises()
            awaitNotice().assertTextContains(refusal)
            UiBoundaryEvidence.outcome("promises", started, null, compose.activity) { "" }
        } catch (error: Throwable) {
            runCatching {
                UiBoundaryEvidence.outcome("promises", started, error, compose.activity) {
                    listOf("promises-screen", "promises-loaded", "promises-scan", "promises-notice").joinToString(" ") { tag ->
                        val nodes = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
                        "$tag=${nodes.size} bounds=${nodes.map { it.boundsInRoot }}"
                    }
                }
            }.onFailure { android.util.Log.i("EAGLE_UI_BOUNDARY", "DIAGNOSTIC_ERROR "+it.javaClass.simpleName) }
            throw error
        } finally {
            if (wasEnabled) registry.setEnabled(ComposioModule.ID, true, confirmed = true, byOwner = false)
        }
    }

    /** The search runs off the main thread: its answer is waited for, not expected in the same frame. */
    private fun awaitNotice() = compose.onNodeWithTag("promises-notice").also { notice ->
        compose.waitUntil(8_000) { runCatching { notice.fetchSemanticsNode() }.isSuccess }
    }

    private fun openPromises() {
        compose.onNodeWithTag("eagle-menu").performClick()
        compose.onNodeWithTag("drawer-promises").performScrollTo().performClick()
    }

    private fun awaitDisplay(id: String) {
        val list = compose.onNodeWithTag("promises-list")
        compose.waitUntil {
            compose.onAllNodes(hasTestTag("promises-loaded")).fetchSemanticsNodes().isNotEmpty()
        }
        list.performScrollToKey(id)
        compose.onNodeWithTag("promise-$id").assertIsDisplayed()
    }

    private fun awaitStatus(store: PromiseStore, id: String, status: PromiseStatus) {
        compose.waitUntil {
            store.load().single { it.id == id }.status == status &&
                compose.onAllNodes(androidx.compose.ui.test.hasTestTag("promise-$id"))
                    .fetchSemanticsNodes().isEmpty()
        }
    }

    private fun fixture(id: String, kind: PromiseKind) = PromiseRecord(
        id, kind, "Fixture", "fixture@example.test", "Promise $id", null,
        id, id, "I will send the report.", 1L, PromiseStatus.OPEN
    )
}
