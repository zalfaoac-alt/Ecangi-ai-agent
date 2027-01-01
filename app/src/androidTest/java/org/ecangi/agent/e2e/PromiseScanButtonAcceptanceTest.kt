package org.ecangi.agent.e2e

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.cleanv2.components.PromisesPresentation
import org.ecangi.agent.cleanv2.components.promisesScreen
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.composio.ComposioModule
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromisePublication
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseScan
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files

/** Real screen and scan engine, isolated registry, synthetic in-process connector/model; no user credentials. */
@RunWith(AndroidJUnit4::class)
class PromiseScanButtonAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun tappingScanChecksTheMailboxAndDisplaysBothGroundedPromisesWithoutDuplicates() {
        val app = compose.activity.applicationContext
        val work = Files.createTempDirectory(app.cacheDir.toPath(), "promise-ui").toFile()
        val registry = ModuleRegistry(work.resolve("modules.json"), ModuleAuditLog(work.resolve("audit.jsonl")))
        val mailbox = OfflinePromiseMailbox()
        val store = PromiseStore(app.filesDir)
        val provider = providerFor(mailbox)
        val entry = PromisePublication.Entry(
            registry = registry,
            scan = { context, approvals, lease, continuation ->
                PromiseScan.run(context, approvals, lease, continuation,
                    inputs = PromiseScan.Inputs({ PromiseScan.Mailbox({ true }, { mailbox.client }) }, { provider }))
            }
        )
        fun fixtureRows() = store.load().filter { it.sourceThreadId == mailbox.thread }
        val other = PromiseRecord(
            "${mailbox.thread}_other", PromiseKind.OWED_BY_OWNER, "Other", "other@example.invalid",
            "I will send the other report.", null, "${mailbox.thread}_other", "${mailbox.sentId}_other",
            "I will send the other report.", 1L, sourceAccount = "0".repeat(64)
        )
        assertEquals(1, store.merge(listOf(other)))

        registry.register(ComposioModule(
            hasKey = { true }, discover = { error("No tool discovery") }, catalog = { error("No shared catalog") },
            link = { error("No account linking") }, ownerText = { error("No tool-driven invocation") }
        ))
        ScreenPolicy.resume()
        assertTrue(!ScreenPolicy.stopped.get())
        try {
            val approvals = SessionToolApproval()
            compose.setContent { MaterialTheme { promisesScreen(approvals, onClose = {}, scanEntry = entry) } }
            compose.waitUntil { compose.onAllNodes(hasTestTag("promises-loaded")).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(0, mailbox.connectionChecks)
            assertEquals(0, mailbox.dispatches.size)
            assertTrue(fixtureRows().isEmpty())
            val account = compose.onNodeWithTag("promises-account-scope")
            val otherLabel = app.getString(R.string.promises_mail_account, "0".repeat(12))
            account.assertTextContains(otherLabel)
            compose.onNodeWithTag("promises-scan").performClick()
            awaitNotice(app.getString(R.string.promises_module_unavailable))
            assertEquals(0, mailbox.connectionChecks)
            assertEquals(0, mailbox.dispatches.size)
            assertTrue(registry.setEnabled(ComposioModule.ID, true, confirmed = true, byOwner = false))
            compose.onNodeWithTag("promises-scan").performClick()
            awaitNotice(app.getString(R.string.promises_scan_partial, 2))
            val rows = fixtureRows()
            assertFirstScan(mailbox, rows, store, otherLabel)
            compose.onNodeWithTag("promises-scan").performClick()
            awaitNotice(app.getString(R.string.promises_scan_partial, 0))
            assertEquals(rows, fixtureRows())
            assertEquals(6, mailbox.dispatches.size)
            assertEquals(2, mailbox.connectionChecks)
            assertEquals(2, mailbox.extractions)
        } finally {
            store.setStatus(other.id, PromiseStatus.DISMISSED)
            fixtureRows().forEach { store.setStatus(it.id, PromiseStatus.DISMISSED) }
            work.deleteRecursively()
        }
    }

    private fun providerFor(mailbox: OfflinePromiseMailbox) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            assertEquals(1, messages.length())
            assertEquals("user", messages.getJSONObject(0).getString("role"))
            assertEquals(0, tools.length())
            assertEquals("none", toolChoice)
            return ModelTurn(mailbox.extract(messages.getJSONObject(0).getString("content")))
        }
    }

    private fun assertFirstScan(
        mailbox: OfflinePromiseMailbox, rows: List<PromiseRecord>, store: PromiseStore, otherLabel: String
    ) {
        val byKind = rows.associateBy { it.kind }
        assertEquals(2, rows.size)
        assertEquals(PromiseKind.entries.toSet(), byKind.keys)
        assertEquals(3, mailbox.dispatches.size)
        assertEquals(1, mailbox.connectionChecks)
        assertEquals(1, mailbox.extractions)
        assertTrue(mailbox.dispatches.all { it.getString("account") == OfflinePromiseMailbox.ACCOUNT })

        assertAccountAndRows(rows, store, otherLabel)
        assertEquals(mailbox.sentId, byKind.getValue(PromiseKind.OWED_BY_OWNER).sourceMessageId)
        assertEquals(mailbox.receivedId, byKind.getValue(PromiseKind.OWED_TO_OWNER).sourceMessageId)
    }

    private fun assertAccountAndRows(
        rows: List<PromiseRecord>, store: PromiseStore, otherLabel: String
    ) {
        val app = compose.activity.applicationContext
        val account = compose.onNodeWithTag("promises-account-scope")
        val checked = checkNotNull(rows.first().sourceAccount)
        val scopes = PromisesPresentation.scopes(store.load())
        val scannedLabel = app.getString(
            R.string.promises_mail_account, PromisesPresentation.scopeSuffix(checked, scopes)
        )
        account.assertTextContains(scannedLabel)
        account.performClick()
        compose.onNodeWithText(otherLabel).performClick()
        compose.onNodeWithTag("promises-notice").assertDoesNotExist()
        account.performClick()
        compose.onNodeWithText(scannedLabel).performClick()
        awaitNotice(app.getString(R.string.promises_scan_partial, 2))
        val list = compose.onNodeWithTag("promises-list")
        rows.forEach { row ->
            list.performScrollToKey(row.id)
            compose.onNodeWithTag("promise-${row.id}").assertIsDisplayed()
            compose.onNodeWithTag("promise-evidence-${row.id}")
                .assertTextContains(row.evidenceQuote, substring = true)
        }
    }

    private fun awaitNotice(text: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("promises-notice") and hasText(text, substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("promises-notice").assertTextContains(text, substring = true)
    }
}
