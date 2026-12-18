package org.ecangi.agent.e2e

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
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

    private fun awaitText(text: String) {
        compose.waitUntil(45_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun nextOutput(output: File): File =
        output.resolveSibling(output.nameWithoutExtension + "-next.txt")

    private fun inputFor(output: File): File = output.resolveSibling(output.nameWithoutExtension + "-source.txt")

    private fun saveFixture(nextCall: CompletableDeferred<Unit>? = null, guarded: Boolean = true, block: (File) -> Unit) {
        val filename = "workspace-${UUID.randomUUID().toString().take(12)}.txt"
        val output = File(context.filesDir, "agent_outputs/$filename")
        val input = inputFor(output)
        if (guarded) {
            check(input.parentFile!!.isDirectory || input.parentFile!!.mkdirs())
            input.writeText(sample)
        }
        // Existing hook bypasses provider credentials; all local tools, policy and real approval remain unchanged.
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        val rounds = AtomicInteger()
        val provider = object : LLMProvider {
            private fun save(id: String, name: String): ModelTurn {
                val args = JSONObject().put("filename", name).put("content", sample).toString()
                return ModelTurn(null, listOf(NativeToolCall(id, "save_to_file", args)))
            }

            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val round = rounds.getAndIncrement()
                if (guarded && round == 0) return ModelTurn(null, listOf(NativeToolCall("ws-read",
                    "read_saved_file", JSONObject().put("filename", input.name).toString())))
                val writeRound = if (guarded) round - 1 else round
                if (writeRound == 0) {
                    if (guarded) {
                        // Require a successful real file read in this request, not just a simulated permission flag.
                        val read = (0 until messages.length()).map { messages.getJSONObject(it) }
                            .last { it.optString("role") == "tool" && it.optString("tool_call_id") == "ws-read" }
                        val result = JSONObject(read.getString("content"))
                        check(result.getBoolean("success"))
                        check(JSONObject(result.getString("output")).getString("content") == sample)
                    }
                    return save("ws-save", filename)
                }
                if (writeRound == 1 && nextCall != null) {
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
            input.delete()
            nextOutput(output).delete()
            output.delete()
        }
    }

    private fun startSave(output: File, guarded: Boolean = true) {
        val request = if (guarded) "Read the saved file ${inputFor(output).name} and save its text as ${output.name}."
            else "Save this draft inside Eagle as ${output.name}: $sample"
        compose.onNodeWithText("Message Eagle...").performTextInput(request)
        // Wait for the input bar to settle before injecting Send; approval is checked only when required.
        var last: androidx.compose.ui.geometry.Rect? = null
        var still = System.nanoTime()
        compose.waitUntil(10_000) {
            val now = compose.onNodeWithContentDescription("Send").fetchSemanticsNode().boundsInRoot
            if (now != last) { last = now; still = System.nanoTime() }
            System.nanoTime() - still > 600_000_000L
        }
        compose.onNodeWithContentDescription("Send").performClick()
        if (guarded) awaitText("Approve saving a file?")
    }

    @Test fun realSavedBytesAppearAsVerifiedOnlyAfterExplicitApproval() = saveFixture { output ->
        startSave(output)
        assertFalse("must not write before approval", output.exists())
        compose.onNode(hasText(output.name) and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.live_workspace_verified)).assertDoesNotExist()

        compose.onNodeWithText("Approve").performClick()
        val verified = context.getString(R.string.live_workspace_verified)
        awaitText(verified)
        compose.onNodeWithTag("eagle-live-workspace").assertIsDisplayed()
        compose.onNodeWithText(verified).assertIsDisplayed()
        // Owner's compact live line (Dec 10 2026): the receipt details are one tap away.
        compose.onNodeWithTag("eagle-live-workspace-details").performClick()
        compose.onNodeWithTag("eagle-live-workspace-log").assertIsDisplayed()
        compose.onNode(hasText(output.name) and hasAnyAncestor(hasTestTag("eagle-live-workspace"))).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.live_workspace_text_readback)).assertIsDisplayed()
        assertEquals("the displayed receipt reflects actual app-private bytes", sample, output.readText())
        EmulatorEvidence.capture("workspace_verified_real_text")
    }

    @Test fun directOwnerSaveIsAutomaticAndVerifiedWithoutApproval() = saveFixture(guarded = false) { output ->
        startSave(output, guarded = false)
        val verified = context.getString(R.string.live_workspace_verified)
        awaitText(verified)
        compose.onNodeWithText("Approve saving a file?").assertDoesNotExist()
        compose.onNodeWithTag("eagle-live-workspace").assertIsDisplayed()
        compose.onNodeWithText(verified).assertIsDisplayed()
        assertEquals("automatic save must still verify the actual bytes", sample, output.readText())
    }

    @Test fun refusingTheApprovalDoesNotCreateAFileOrShowVerified() = saveFixture { output ->
        startSave(output)
        assertFalse(output.exists())
        compose.onNodeWithText("Deny").performClick()
        val blocked = context.getString(R.string.live_workspace_blocked)
        awaitText(blocked)
        compose.onNodeWithText(blocked).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.live_workspace_verified)).assertDoesNotExist()
        assertFalse("a refused operation must never create the file", output.exists())
    }

    @Test fun existingFileIsNotOverwrittenOrReportedAsSuccess() = saveFixture { output ->
        val previous = "Do not overwrite this actual file."
        output.parentFile!!.mkdirs()
        output.writeText(previous)
        startSave(output)
        compose.onNodeWithText("Approve").performClick()
        // The write is refused and the native verdict is FAILED (a refused write is a known failure, not an unknown one);
        // an unknown outcome would be labelled unverified. Either honest label is acceptable; success never is.
        val failed = context.getString(R.string.live_workspace_failed)
        val unverified = context.getString(R.string.live_workspace_unverified)
        compose.waitUntil(45_000) {
            listOf(failed, unverified).any { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
        }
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
        saveFixture(nextCall) { first ->
            startSave(first)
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
        saveFixture(nextCall) { first ->
            startSave(first)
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
}
