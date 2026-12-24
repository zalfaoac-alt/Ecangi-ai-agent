package org.ecangi.agent.e2e

import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.components.HealthDialog
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.util.concurrent.atomic.AtomicBoolean

/** Diagnosis only, never merged: who reads the semantics on the main thread while the test reads them. */
@RunWith(Parameterized::class)
class HealthSemanticsDiagnosisTest(private val mode: String, private val n: Int) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}-{1}") fun runs() =
            (1..220).flatMap { n -> listOf("plain", "drawn").map { arrayOf<Any>(it, n) } }
        const val TAG = "SEMRACE"
    }
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun short(stack: Array<StackTraceElement>) = stack.filter { "compose" in it.className || "android.view" in it.className }
        .take(45).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName }

    @Test fun read() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val main = Looper.getMainLooper().thread
        val go = AtomicBoolean(true)
        // A slow phone: the frames of the dialog take long, as in the two failed runs.
        val busy = List(8) { Thread { var x = 1L; while (go.get()) x = x * 31 + 7; if (x == 0L) Log.i(TAG, "x") }.apply { start() } }
        val last = hasText(app.getString(R.string.health_audit_copy)) and isEnabled()
        try {
            compose.setContent { MaterialTheme { HealthDialog {} } }
            compose.waitUntil(20_000) { compose.onAllNodes(last).fetchSemanticsNodes().isNotEmpty() }
            if (mode == "drawn") compose.waitUntil(20_000) { compose.runOnUiThread {
                android.view.inspector.WindowInspector.getGlobalWindowViews().none { it.isDirty || it.isLayoutRequested } } }
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(app.getString(R.string.health_copy_safe)))
            Log.i(TAG, "OK $mode-$n")
        } catch (e: IllegalArgumentException) {
            Log.i(TAG, "RACE $mode-$n main=${short(main.stackTrace)}")
        } catch (e: Throwable) {
            Log.i(TAG, "OTHER $mode-$n ${e.javaClass.simpleName} ${e.message?.take(200)}")
        } finally { go.set(false); busy.forEach { it.join() } }
    }
}
