package org.ecangi.agent.e2e

import android.content.ClipDescription
import android.content.ClipboardManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.components.HealthDialog
import org.ecangi.agent.iaaa.diag.Diagnostics
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exact UI entry + real Android clipboard. The single failure is inert synthetic input; no service is called. */
@RunWith(AndroidJUnit4::class)
class HealthReportAcceptanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun displaysGroupedLocalFailureAndCopiesOnlySanitizedEvidence() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val history = Diagnostics.failureHistory(app)
        val now = System.currentTimeMillis()
        history.record("read_web_page", """{"success":false,"httpCode":504,"url":"https://example.test/PRIVATE-INPUT"}""", Diagnostics.build, now)
        history.record("read_web_page", "TOOL_FAILED:SocketTimeoutException:PRIVATE-INPUT", Diagnostics.build, now + 1)
        compose.setContent { MaterialTheme { HealthDialog {} } }
        val copy = app.getString(R.string.health_copy_safe)
        compose.waitUntil { compose.onAllNodes(hasText(copy) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Read a web page · TIMEOUT", substring = true))
        compose.onNodeWithText("Read a web page · TIMEOUT", substring = true).assertIsDisplayed()
        EmulatorEvidence.capture("health-report-failure-group")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(copy))
        compose.onNodeWithText(copy).performClick()
        compose.onNodeWithText(app.getString(R.string.health_copy_done)).assertIsDisplayed()
        compose.runOnIdle {
            val clipboard = requireNotNull(app.getSystemService(ClipboardManager::class.java))
            val clip = requireNotNull(clipboard.primaryClip)
            val summary = clip.getItemAt(0).text.toString()
            assertTrue(summary.contains("TIMEOUT"))
            assertTrue(summary.contains("2×"))
            assertTrue(summary.contains("DeepSeek: today"))
            assertTrue(summary.contains("Composio: today"))
            assertTrue(clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
            assertFalse(summary.contains("PRIVATE-INPUT"))
            assertFalse(summary.contains("example.test"))
            clipboard.clearPrimaryClip()
        }
    }
}
