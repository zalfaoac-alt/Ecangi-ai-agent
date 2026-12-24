package org.ecangi.agent.e2e

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import org.ecangi.agent.iaaa.governance.ActionGate
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exact UI entry + real Android clipboard. The two tool failures are inert synthetic input; no service is called. */
@RunWith(AndroidJUnit4::class)
class HealthReportAcceptanceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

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
        val copy = app.getString(R.string.health_copy_safe)
        val clipboard = requireNotNull(app.getSystemService(ClipboardManager::class.java))
        val control = "Eagle synthetic clipboard control"
        try {
            // The clipboard control belongs to the foreground host. Establish it before opening the
            // dialog, so the check cannot race the change from the host window to the dialog window.
            compose.waitUntil {
                compose.runOnUiThread { compose.activity.hasWindowFocus() }
            }
            compose.runOnIdle { clipboard.setPrimaryClip(ClipData.newPlainText(control, control)) }
            compose.waitUntil {
                compose.runOnUiThread { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == control }
            }
            compose.setContent { MaterialTheme { HealthDialog {} } }
            compose.waitUntil { compose.onAllNodes(hasText(copy) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            awaitLoaded(app)
            compose.onNode(hasScrollAction()).performScrollToNode(hasText("Read a web page · TIMEOUT", substring = true))
            compose.onNodeWithText("Read a web page · TIMEOUT", substring = true).assertIsDisplayed()
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(copy))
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
    @Test fun reportsAnUnclassifiedToolBlockedByTheRealGateExactlyOnce() {
        val name = "unclassified_fixture"
        val tool = ActionGate.guard(object : NativeTool {
            override val definition = ToolDefinition(name, "Synthetic module operation", JSONObject())
            override suspend fun execute(arguments: JSONObject): String = error("A refused tool must never run")
        })
        val provider = object : LLMProvider {
            var first = true
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                if (first) {
                    first = false
                    ModelTurn(null, listOf(NativeToolCall("unclassified-call", name, "{}")))
                } else ModelTurn("The synthetic operation was refused.")
        }
        val receipt = runBlocking {
            NativeToolOrchestrator(provider, listOf(tool), mapOf(name to ToolPermission.READ_ONLY), allowModules = false)
                .run("Run the synthetic operation.").toolResults.single()
        }
        assertFalse(receipt.success)
        assertTrue(ActionGate.isRefusal(receipt.output))
        compose.setContent { MaterialTheme { HealthDialog {} } }
        val copy = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.health_copy_safe)
        compose.waitUntil { compose.onAllNodes(hasText(copy) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        awaitLoaded(InstrumentationRegistry.getInstrumentation().targetContext)
        val label = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.health_blocked_by_eagle)
        val blocked = hasText("Run a tool · $label · PERMISSION_DENIED", substring = true)
        compose.onNode(hasScrollAction()).performScrollToNode(blocked)
        compose.onNode(blocked and hasText("1×", substring = true)).assertIsDisplayed()
        assertEquals(1, compose.onAllNodes(blocked).fetchSemanticsNodes().size)
    }

    @Test fun selfAuditSummaryCopiesOnlyPublicSafeEvidenceFromTheHealthDialog() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val fixtures = java.io.File(app.noBackupFilesDir, "turn-trace").apply { mkdirs() }
        val fixture = java.io.File(fixtures, "${System.currentTimeMillis()}-${java.util.UUID.randomUUID()}.json")
        val privateMarker = "password: synthetic-audit-sensitive-marker"
        fixture.writeText(privateMarker)
        val clipboard = requireNotNull(app.getSystemService(ClipboardManager::class.java))
        val copy = app.getString(R.string.health_audit_copy)
        try {
            compose.setContent { MaterialTheme { HealthDialog {} } }
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(copy))
            compose.waitUntil { compose.onAllNodes(hasText(copy) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(copy).performTouchInput { click() }
            compose.waitUntil {
                compose.runOnUiThread { clipboard.primaryClip?.getItemAt(0)?.text?.startsWith("Eagle Self-Audit") == true }
            }
            compose.runOnIdle {
                val copied = requireNotNull(clipboard.primaryClip)
                assertTrue(copied.getItemAt(0).text.contains("INCOMPLETE AUDIT"))
                val sha = org.ecangi.agent.BuildConfig.AUDIT_COMMIT
                val version = org.ecangi.agent.BuildConfig.VERSION_NAME
                val expectedBuild = if (sha.matches(Regex("[0-9a-f]{40}"))) "$version · commit $sha" else "BUILD_UNKNOWN"
                assertTrue(copied.getItemAt(0).text.contains("App $expectedBuild"))
                assertTrue(copied.getItemAt(0).text.contains("Build evidence gaps:"))
                assertFalse(copied.getItemAt(0).text.contains(privateMarker))
                assertTrue(copied.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
            }
        } finally { fixture.delete() }
    }
    @Test fun selfCheckRunsSyntheticFixturesAndCopiesTheActualPartialCoverage() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val clipboard = requireNotNull(app.getSystemService(ClipboardManager::class.java))
        val stopped = org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped
        val before = stopped.getAndSet(false)
        val suite = AtomicReference<Pair<Job, java.util.UUID>>()
        try {
            compose.setContent { MaterialTheme { HealthDialog(onSuiteStarted = { job, id -> suite.set(job to id) }) {} } }
            val start = app.getString(R.string.health_suite_start)
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(start))
            val beforeClick = android.os.SystemClock.elapsedRealtime()
            compose.onNodeWithText(start).performTouchInput { click() }
            val suiteId = awaitSuite(suite)
            val actualTrials = readDurationRecord(suiteId, "FIXTURE", beforeClick)
            compose.onNode(hasTestTag("health-selfcheck-finished")).assertExists()
            val copy = app.getString(R.string.health_audit_copy)
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(copy))
            compose.onNodeWithText(copy).performTouchInput { click() }
            compose.runOnIdle {
                val report = requireNotNull(clipboard.primaryClip).getItemAt(0).text.toString()
                assertTrue(report, report.contains("FIXTURE suite:"))
                assertEquals(actualTrials, suiteTrialDenominator(report, "FIXTURE"))
                assertTrue(report, report.contains("8/9 scenarios observed"))
                assertFalse(report.contains("synthetic fixture"))
                assertFalse(report.contains("Cedar District"))
                assertFalse(report.contains("Synthetic file:"))
            }
        } finally {
            stopped.set(before)
        }
    }
    @Test fun localSelfCheckCanBeSelectedAndCopiesOnlyLocalCoverage() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val clipboard = requireNotNull(app.getSystemService(ClipboardManager::class.java))
        val stopped = org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped
        val before = stopped.getAndSet(false)
        val suite = AtomicReference<Pair<Job, java.util.UUID>>()
        try {
            compose.setContent { MaterialTheme { HealthDialog(onSuiteStarted = { job, id -> suite.set(job to id) }) {} } }
            val mode = app.getString(R.string.health_suite_mode, app.getString(R.string.health_suite_fixture))
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(mode))
            compose.onNodeWithText(mode).performTouchInput { click() }
            compose.onNodeWithText(app.getString(R.string.health_suite_local)).performTouchInput { click() }
            val start = app.getString(R.string.health_suite_start)
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(start))
            val beforeClick = android.os.SystemClock.elapsedRealtime()
            compose.onNodeWithText(start).performTouchInput { click() }
            val suiteId = awaitSuite(suite)
            val actualTrials = readDurationRecord(suiteId, "LOCAL", beforeClick)
            compose.onNode(hasTestTag("health-selfcheck-finished")).assertExists()
            val prefix = app.getString(R.string.health_suite_local_finished).substringBefore("%1\$d").trimEnd()
            compose.onNode(hasTestTag("health-selfcheck-finished")).assertTextContains(prefix, substring = true)
            val copy = app.getString(R.string.health_audit_copy)
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(copy))
            compose.onNodeWithText(copy).performTouchInput { click() }
            compose.runOnIdle {
                val report = requireNotNull(clipboard.primaryClip).getItemAt(0).text.toString()
                assertTrue(report, report.contains("LOCAL suite:"))
                assertEquals(actualTrials, suiteTrialDenominator(report, "LOCAL"))
                assertTrue(report, report.contains("1/9 scenarios observed"))
                assertTrue(report, report.contains("no model or provider was used"))
                assertFalse(report.contains("FIXTURE_OBSERVED"))
            }
        } finally { stopped.set(before) }
    }

    /**
     * The dialog reads three stores one after the other; the audit is the last. Later nothing changes by itself, but
     * the frame that shows it may still have to be drawn. The test framework does not count drawing as work, and it
     * reads the screen on its own thread: both at once is an error (runs 51594057187 and 51623672162).
     */
    private fun awaitLoaded(context: android.content.Context) {
        val last = hasText(context.getString(R.string.health_audit_copy)) and isEnabled()
        compose.waitUntil { compose.onAllNodes(last).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil {
            compose.runOnUiThread {
                android.view.inspector.WindowInspector.getGlobalWindowViews()
                    .none { it.isDirty || it.isLayoutRequested }
            }
        }
    }

    private fun suiteTrialDenominator(report: String, mode: String): Int =
        Regex("(?m)^$mode suite: [0-9]+/([0-9]+) passed;").find(report)!!.groupValues[1].toInt()

    private fun readDurationRecord(id: java.util.UUID, mode: String, beforeClick: Long): Int {
        val command = "logcat -d --pid=${android.os.Process.myPid()} -v raw -s EagleSelfCheck:I"
        val log = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        ).bufferedReader().use { it.readText() }
        val afterJoinRead = android.os.SystemClock.elapsedRealtime()
        val records = log.lineSequence().filter { it.startsWith("selfcheck_duration suite_id=$id ") }.toList()
        assertEquals("Exactly one production receipt for $id", 1, records.size)
        val fields = records.single().split(' ').drop(1).associate { it.substringBefore('=') to it.substringAfter('=') }
        assertEquals(android.os.Build.VERSION.SDK_INT, fields.getValue("api").toInt())
        assertEquals(mode, fields.getValue("mode"))
        assertEquals("COMPLETED", fields.getValue("end_state"))
        val start = fields.getValue("start_monotonic_ms").toLong()
        val end = fields.getValue("end_monotonic_ms").toLong()
        assertTrue(beforeClick <= start && start < end && end <= afterJoinRead)
        assertEquals(end - start, fields.getValue("duration_ms").toLong())
        return fields.getValue("trial_count").toInt().also { assertTrue(it > 0) }
    }

    private fun awaitSuite(suite: AtomicReference<Pair<Job, java.util.UUID>>): java.util.UUID {
        val (run, id) = requireNotNull(suite.get()) { "The Start action did not launch the Self-Check suite" }
        runBlocking { run.join() }
        compose.waitForIdle()
        return id
    }
}
