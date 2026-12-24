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
            (1..140).flatMap { n -> listOf("plain", "settled").map { arrayOf<Any>(it, n) } }
        const val TAG = "SEMRACE"
    }
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun short(stack: Array<StackTraceElement>) = stack.filter { "compose" in it.className || "android.view" in it.className }
        .take(45).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName }

    @Test fun read() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        InstrumentationRegistry.getInstrumentation().uiAutomation
        val main = Looper.getMainLooper().thread
        val go = AtomicBoolean(true)
        val sampler = Thread {
            val seen = HashSet<String>()
            while (go.get()) {
                val s = main.stackTrace
                if (s.any { it.methodName.startsWith("observeReads") || it.methodName.contains("CollapsedSemantics") })
                    if (seen.add(short(s))) Log.i(TAG, "MAIN $mode-$n ${short(s)}")
            }
        }
        compose.setContent { MaterialTheme { HealthDialog {} } }
        val last = hasText(app.getString(R.string.health_audit_copy)) and isEnabled()
        try {
            compose.waitUntil(10_000) { compose.onAllNodes(last).fetchSemanticsNodes().isNotEmpty() }
            sampler.start()
            if (mode == "settled") Thread.sleep(400)
            repeat(12) { i ->
                compose.onNode(hasScrollAction()).performScrollToNode(hasText(app.getString(R.string.health_copy_safe)))
                Log.i(TAG, "OK $mode-$n-$i")
            }
        } catch (e: IllegalArgumentException) {
            Log.i(TAG, "RACE $mode-$n main=${short(main.stackTrace)} at=${short(e.stackTrace)}")
        } finally { go.set(false) }
    }
}
