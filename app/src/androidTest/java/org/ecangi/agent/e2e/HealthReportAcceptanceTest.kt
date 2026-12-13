package org.ecangi.agent.e2e

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.view.inspector.WindowInspector
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.components.HealthDialog
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exact UI entry + real Android clipboard. The two tool failures are inert synthetic input; no service is called. */
@RunWith(AndroidJUnit4::class)
class HealthReportAcceptanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun displaysGroupedLocalFailureAndCopiesOnlySanitizedEvidence() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        var invocations = 0
        val tool = object : NativeTool {
            override val definition = ToolDefinition("read_web_page", "Fake web read", JSONObject())
            override suspend fun execute(arguments: JSONObject): String {
                invocations++
                return """{"success":false,"httpCode":504,"url":"https://example.test/PRIVATE-INPUT"}"""
            }
        }
        runBlocking {
            repeat(2) {
                val provider = object : LLMProvider {
                    var first = true
                    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                        if (first) {
                            first = false
                            ModelTurn(null, listOf(NativeToolCall("synthetic-call", "read_web_page", "{}")))
                        } else ModelTurn("The synthetic read timed out.")
                }
                val receipt = NativeToolOrchestrator(provider, listOf(tool),
                    mapOf("read_web_page" to ToolPermission.READ_ONLY), allowModules = false)
                    .run("Read the synthetic example.").toolResults.single()
                assertFalse(receipt.success)
            }
        }
        assertEquals(2, invocations)
        compose.setContent { MaterialTheme { HealthDialog {} } }
        val copy = app.getString(R.string.health_copy_safe)
        compose.waitUntil { compose.onAllNodes(hasText(copy) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Read a web page · TIMEOUT", substring = true))
        compose.onNodeWithText("Read a web page · TIMEOUT", substring = true).assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(copy))
        val clipboard = requireNotNull(app.getSystemService(ClipboardManager::class.java))
        val control = "Eagle synthetic clipboard control"
        try {
            // A semantic node may be visible before Android grants its process input focus.
            compose.waitUntil {
                compose.runOnUiThread { WindowInspector.getGlobalWindowViews().any { it.hasWindowFocus() } }
            }
            compose.runOnIdle { clipboard.setPrimaryClip(ClipData.newPlainText(control, control)) }
            compose.waitUntil {
                compose.runOnUiThread { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == control }
            }
            compose.onNodeWithText(copy).performTouchInput { click() }
            compose.onNodeWithText(app.getString(R.string.health_copy_done)).assertIsDisplayed()
            var copied: ClipData? = null
            compose.waitUntil {
                compose.runOnUiThread {
                    copied = clipboard.primaryClip
                    copied?.description?.label?.toString() == "Eagle health summary"
                }
            }
            val clip = checkNotNull(copied)
            assertEquals("Eagle health summary", clip.description.label.toString())
            assertEquals(1, clip.itemCount)
            val summary = clip.getItemAt(0).text.toString()
            assertTrue(summary.contains("TIMEOUT"))
            assertTrue(summary.contains("2×"))
            assertTrue(summary.contains("DeepSeek: today"))
            assertTrue(summary.contains("Composio: today"))
            assertTrue(clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
            assertFalse(summary.contains("PRIVATE-INPUT"))
            assertFalse(summary.contains("example.test"))
        } finally {
            compose.runOnIdle { clipboard.clearPrimaryClip() }
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Read a web page · TIMEOUT", substring = true))
        EmulatorEvidence.capture("health-report-failure-group")
    }
}
