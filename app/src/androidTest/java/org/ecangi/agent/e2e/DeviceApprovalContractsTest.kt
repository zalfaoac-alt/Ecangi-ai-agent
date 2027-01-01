package org.ecangi.agent.e2e

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.cleanv2.components.ToolApprovalDialog
import org.ecangi.agent.iaaa.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/** Real native approval policy and actual approval dialog, synthetic local tools (no network). */
@RunWith(AndroidJUnit4::class)
class DeviceApprovalContractsTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun oneSearchApprovalCoversSameScopeAndNewPrivateMaterialRequiresAnother() = runBlocking {
        val approvals = SessionToolApproval()
        val queries = CopyOnWriteArrayList<String>()
        fun tool(name: String, body: (JSONObject) -> String) = object : NativeTool {
            override val definition = ToolDefinition(name, "Local fixture", JSONObject().put("type", "object"))
            override suspend fun execute(arguments: JSONObject) = body(arguments)
        }
        val recall = tool("recall") { args ->
            JSONObject().put("entries", JSONArray().put(JSONObject().put("value",
                if (args.getString("query") == "first") "Zephyrine works at Acmecorp" else "Quillfeather is the doctor"))).toString()
        }
        val search = tool("web_search") { args ->
            queries += args.getString("query")
            JSONObject().put("results", JSONArray()).toString()
        }
        fun call(id: String, name: String, q: String) =
            NativeToolCall(id, name, JSONObject().put("query", q).toString())
        val model = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if ((0 until messages.length()).any { messages.optJSONObject(it)?.optString("role") == "tool" })
                    return ModelTurn("Fixture completed", finishReason = "stop")
                return ModelTurn(null, listOf(
                    call("r1", "recall", "first"), call("s1", "web_search", "Zephyrine news"),
                    call("s2", "web_search", "Acmecorp Zephyrine"),
                    call("r2", "recall", "second"), call("s3", "web_search", "Quillfeather clinic")
                ), finishReason = "tool_calls")
            }
        }
        compose.runOnUiThread {
            compose.activity.setContent {
                MaterialTheme {
                    val pending by approvals.pending.collectAsState(Dispatchers.Main.immediate)
                    pending?.let { request -> key(request.id) {
                        ToolApprovalDialog(request, approvals::decide, onStop = {})
                    } }
                }
            }
        }
        val result = async(Dispatchers.Default) {
            NativeToolOrchestrator(model, listOf(recall, search),
                mapOf("recall" to ToolPermission.READ_ONLY, "web_search" to ToolPermission.READ_ONLY),
                approvals, allowModules = false).run("Find fixture information")
        }
        // Pending is published on the worker before Android measures the dialog window.
        // Keep the existing deadline, but synchronize with the visible card and its exact preview.
        val dialog = compose.onNodeWithTag("eagle-amber-approval")
        fun awaitVisibleApproval(expectedQuery: String, previousId: String? = null) {
            compose.waitUntil(45_000L) {
                val request = approvals.pending.value
                request != null && request.id != previousId && request.preview.contains(expectedQuery) &&
                    dialog.isDisplayed() && compose.onNodeWithText(request.preview).isDisplayed() &&
                    approvals.pending.value?.id == request.id
            }
        }
        try {
            awaitVisibleApproval("Zephyrine news")
            val first = requireNotNull(approvals.pending.value)
            assertTrue(first.preview.contains("Zephyrine news"))
            assertTrue("No search before approval", queries.isEmpty())
            dialog.assertIsDisplayed()
            compose.onNodeWithText(first.preview).assertIsDisplayed()
            compose.onAllNodesWithTag("eagle-amber-approval").assertCountEquals(1)
            compose.onNode(hasText("Approve") or hasText("نفّذ")).performClick()
            awaitVisibleApproval("Quillfeather clinic", first.id)
            val second = requireNotNull(approvals.pending.value)
            assertTrue(second.preview.contains("Quillfeather clinic"))
            assertNotEquals(first.id, second.id)
            assertEquals(listOf("Zephyrine news", "Acmecorp Zephyrine"), queries.toList())
            dialog.assertIsDisplayed()
            compose.onNodeWithText(second.preview).assertIsDisplayed()
            compose.onAllNodesWithTag("eagle-amber-approval").assertCountEquals(1)
            compose.onNode(hasText("Approve") or hasText("نفّذ")).performClick()
            compose.waitUntil(45_000L) { result.isCompleted }
            assertEquals(3, result.await().toolResults.count { it.name == "web_search" && it.success })
            assertEquals(listOf("Zephyrine news", "Acmecorp Zephyrine", "Quillfeather clinic"), queries.toList())
            compose.onNodeWithTag("eagle-amber-approval").assertDoesNotExist()
        } finally {
            result.cancelAndJoin()
        }
    }

    /** A window of another app over the question would steal his yes: Android itself reports that it is kept away. */
    @Test fun noOtherAppCanLieOverTheQuestionWhileItIsOpen() {
        fun kept() = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
                .executeShellCommand("dumpsys window windows")).use { String(it.readBytes()) }
            .contains("HIDE_NON_SYSTEM_OVERLAY_WINDOWS")
        val open = androidx.compose.runtime.mutableStateOf(false)
        compose.runOnUiThread {
            compose.activity.setContent {
                MaterialTheme {
                    if (open.value) ToolApprovalDialog(
                        org.ecangi.agent.cleanv2.PendingToolApproval("a", "read_web_page", "https://example.com", ""),
                        { _, _ -> }, onStop = {})
                }
            }
        }
        compose.waitForIdle()
        assertFalse("nothing is asked yet", kept())
        compose.runOnUiThread { open.value = true }
        compose.onNodeWithTag("eagle-amber-approval").assertIsDisplayed()
        compose.waitUntil(20_000L) { kept() }
    }
}
