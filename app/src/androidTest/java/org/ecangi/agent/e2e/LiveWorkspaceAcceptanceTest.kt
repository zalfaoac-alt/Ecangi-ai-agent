package org.ecangi.agent.e2e

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.components.LiveWorkspacePanel
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Only the model's routing is scripted. UI decision, storage, bytes and verification are production code. */
@RunWith(AndroidJUnit4::class)
class LiveWorkspaceAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val sample = "Local execution acceptance sample.\nمحتوى اختبار محلي\n"

    private var diagLastLog = 0L
    private fun diagSnapshot(text: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - diagLastLog < 5_000) return
        diagLastLog = now
        val amber = compose.onAllNodes(hasTestTag("eagle-amber-approval"), useUnmergedTree = true).fetchSemanticsNodes().size
        val approveTitle = compose.onAllNodesWithText("Approve saving a file?").fetchSemanticsNodes().size
        val approveBtn = compose.onAllNodesWithText("Approve").fetchSemanticsNodes().size
        val send = compose.onAllNodesWithContentDescription("Send").fetchSemanticsNodes().size
        val rounds = modelRounds.get()
        android.util.Log.i("LIVE_DIAG", "t=$now waiting='$text' rounds=$rounds amberTag=$amber titleText=$approveTitle approveBtn=$approveBtn sendDesc=$send")
    }

    private fun awaitText(text: String) {
        try {
            compose.waitUntil(45_000) {
                diagSnapshot(text)
                compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) {
            android.util.Log.e("LIVE_DIAG", "TIMEOUT waiting for '$text' rounds=${modelRounds.get()}")
            compose.onRoot().printToLog("LIVE_DIAG")
            throw e
        }
    }

    private val modelRounds = AtomicInteger()

    private fun nextOutput(output: File): File =
        output.resolveSibling(output.nameWithoutExtension + "-next.txt")

    private fun approvedFixture(nextCall: CompletableDeferred<Unit>? = null, content: String = sample, block: (File) -> Unit) {
        val filename = "workspace-${UUID.randomUUID().toString().take(12)}.txt"
        val output = File(context.filesDir, "agent_outputs/$filename")
        // Existing hook bypasses provider credentials; all local tools, policy and real approval remain unchanged.
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        val rounds = AtomicInteger()
        val provider = object : LLMProvider {
            private fun save(id: String, name: String): ModelTurn {
                val args = JSONObject().put("filename", name).put("content", content).toString()
                return ModelTurn(null, listOf(NativeToolCall(id, "save_to_file", args)))
            }

            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val round = rounds.getAndIncrement()
                modelRounds.set(round + 1)
                android.util.Log.i("LIVE_DIAG", "model complete round=$round t=${android.os.SystemClock.elapsedRealtime()}")
                if (round == 0) return save("ws-save", filename)
                if (round == 1 && nextCall != null) {
                    nextCall.await()
                    return save("ws-next-save", nextOutput(output).name)
                }
                return ModelTurn("""{"mode":"chat","answer":"Review the local receipt below.","citations":[]}""")
            }
        }
        ModelProviderFactory.modelOverride = { provider }
        try {
            block(output)
        } finally {
            nextCall?.cancel()
            nextOutput(output).delete()
            output.delete()
        }
    }

    private fun probe(stage: String) {
        val typed = compose.onAllNodesWithText("Save the draft inside Eagle.", useUnmergedTree = true).fetchSemanticsNodes().size
        val send = compose.onAllNodesWithContentDescription("Send", useUnmergedTree = true).fetchSemanticsNodes().size
        val stop = compose.onAllNodesWithContentDescription("Stop response", useUnmergedTree = true).fetchSemanticsNodes().size
        val spinner = compose.onAllNodesWithText("Message Eagle...", useUnmergedTree = true).fetchSemanticsNodes().size
        android.util.Log.i("LIVE_PROBE", "stage=$stage t=${android.os.SystemClock.elapsedRealtime()} typedNodes=$typed sendNodes=$send stopNodes=$stop placeholderNodes=$spinner rounds=${modelRounds.get()}")
    }

    private fun typeAndSend(text: String) {
        // Readiness gate (not a longer timeout): wait until the chat input exists and the frame tree is idle before typing,
        // and until the Send control exists before clicking. Same 10 s bound for both; nothing else changes.
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Message Eagle...").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText("Message Eagle...").performTextInput(text)
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Send").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        probe("before-click")
        compose.onNodeWithContentDescription("Send").performClick()
        probe("after-click")
    }

    private fun startSave() {
        typeAndSend("Save the draft inside Eagle.")
        awaitText("Approve saving a file?")
    }

    @Test fun realSavedBytesAppearAsVerifiedOnlyAfterExplicitApproval() = approvedFixture { output ->
        startSave()
        assertFalse("must not write before approval", output.exists())
        compose.onNode(hasText(output.name) and hasAnyAncestor(isDialog())).assertIsDisplayed()
        // Full action before approval: the whole content is displayed as one text inside the approval dialog.
        compose.onNode(hasText(sample) and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNodeWithText("Approve").assertIsDisplayed()
        compose.onNodeWithText("Deny").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.live_workspace_verified)).assertDoesNotExist()

        compose.onNodeWithText("Approve").performClick()
        val verified = context.getString(R.string.live_workspace_verified)
        awaitText(verified)
        compose.onNodeWithTag("eagle-live-workspace").assertIsDisplayed()
        compose.onNodeWithText(verified).assertIsDisplayed()
        compose.onNode(hasText(output.name) and hasAnyAncestor(hasTestTag("eagle-live-workspace"))).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.live_workspace_text_readback)).assertIsDisplayed()
        assertEquals("the displayed receipt reflects actual app-private bytes", sample, output.readText())
        compose.onNodeWithTag("eagle-live-workspace-details").performClick()
        compose.onNodeWithTag("eagle-live-workspace-log").assertIsDisplayed()
        EmulatorEvidence.capture("workspace_verified_real_text")
    }

    @Test fun refusingTheApprovalDoesNotCreateAFileOrShowVerified() = approvedFixture { output ->
        startSave()
        assertFalse(output.exists())
        compose.onNodeWithText("Deny").performClick()
        val blocked = context.getString(R.string.live_workspace_blocked)
        awaitText(blocked)
        compose.onNodeWithText(blocked).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.live_workspace_verified)).assertDoesNotExist()
        assertFalse("a refused operation must never create the file", output.exists())
    }

    @Test fun existingFileIsNotOverwrittenOrReportedAsSuccess() = approvedFixture { output ->
        val previous = "Do not overwrite this actual file."
        output.parentFile!!.mkdirs()
        output.writeText(previous)
        startSave()
        compose.onNodeWithText("Approve").performClick()
        // The orchestrator only sees a write exception. Without an exact preflight receipt, report uncertainty.
        val unverified = context.getString(R.string.live_workspace_unverified)
        awaitText(unverified)
        compose.onNodeWithText(unverified).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.live_workspace_verified)).assertDoesNotExist()
        assertEquals(previous, output.readText())
    }

    @Test fun indexedSourceLabelNeverDisplaysItsSyntheticStatusOrPrivatePayload() {
        val journal = LiveExecutionJournal("indexed-workspace")
        compose.runOnUiThread {
            compose.activity.setContent {
                MaterialTheme { LiveWorkspacePanel(journal.events.collectAsState().value) }
            }
        }
        compose.onNodeWithTag("eagle-live-web-host").assertDoesNotExist()
        val receipt = JSONObject().put("success", true).put("httpCode", 200).put("truncated", false)
            .put("verification", "PUBLIC_PAGE_UNTRUSTED").put("text", "synthetic-private-excerpt")
            .put("sourceId", UUID.randomUUID().toString()).put("extractor", "exa")
            .put("url", "https://data.example.org/account?token=secret")
        journal.indexedWebExtract("indexed-result", receipt.toString())
        val caption = context.getString(R.string.live_workspace_web_indexed)
        awaitText(caption)
        compose.onNodeWithTag("eagle-live-web-host").assertIsDisplayed()
        compose.onNodeWithText("data.example.org").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.live_workspace_http, 200)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.live_workspace_verified)).assertDoesNotExist()
        compose.onNodeWithText("synthetic-private-excerpt", substring = true).assertDoesNotExist()
        compose.onNodeWithText("token=secret", substring = true).assertDoesNotExist()
    }

    @Test fun newApprovalClosesReadOnlyDetailsBeforeAnySecondWrite() {
        val nextCall = CompletableDeferred<Unit>()
        approvedFixture(nextCall) { first ->
            startSave()
            compose.onNodeWithText("Approve").performClick()
            awaitText(context.getString(R.string.live_workspace_verified))
            compose.onNodeWithTag("eagle-live-workspace-details").performClick()
            compose.onNodeWithTag("eagle-live-workspace-log").assertIsDisplayed()
            compose.onNode(hasTestTag("eagle-live-workspace-log") and hasAnyAncestor(isDialog())).assertDoesNotExist()

            val second = nextOutput(first)
            nextCall.complete(Unit)
            awaitText("Approve saving a file?")
            compose.onNodeWithTag("eagle-live-workspace-log").assertDoesNotExist()
            compose.onNode(hasText(second.name) and hasAnyAncestor(isDialog())).assertIsDisplayed()
            assertFalse("approval for the first file never approves the second", second.exists())

            compose.onNodeWithText("Deny").performClick()
            awaitText(context.getString(R.string.live_workspace_blocked))
            compose.onNodeWithTag("eagle-live-workspace-log").assertDoesNotExist()
            assertEquals(sample, first.readText())
            assertFalse(second.exists())
        }
    }

    @Test fun pendingApprovalDismissesTheQuestionLadderBeforeAnySecondWrite() {
        val nextCall = CompletableDeferred<Unit>()
        approvedFixture(nextCall) { first ->
            startSave()
            compose.onNodeWithText("Approve").performClick()
            awaitText(context.getString(R.string.live_workspace_verified))
            compose.onNodeWithTag("eagle-chat-questions").performClick()
            compose.onNodeWithTag("eagle-chat-question-list").assertIsDisplayed()
            nextCall.complete(Unit)
            awaitText("Approve saving a file?")
            compose.onNodeWithTag("eagle-chat-question-list").assertDoesNotExist()
            compose.onNodeWithText("Deny").performClick()
            awaitText(context.getString(R.string.live_workspace_blocked))
            assertEquals(sample, first.readText())
            assertFalse(nextOutput(first).exists())
        }
    }

    /** Oversized content is refused by policy before any approval card: no card, no file, no success. */
    @Test fun oversizedWriteIsRefusedWithoutApprovalCard() = approvedFixture(content = "س".repeat(20_001)) { output ->
        typeAndSend("Save the draft inside Eagle.")
        compose.waitUntil(20_000) { modelRounds.get() >= 2 }
        compose.waitForIdle()
        assertEquals("no approval card may open for oversized content", 0,
            compose.onAllNodesWithText("Approve saving a file?").fetchSemanticsNodes().size)
        assertFalse("oversized content must not be written", output.exists())
        compose.onNodeWithText(context.getString(R.string.live_workspace_verified)).assertDoesNotExist()
    }
}
