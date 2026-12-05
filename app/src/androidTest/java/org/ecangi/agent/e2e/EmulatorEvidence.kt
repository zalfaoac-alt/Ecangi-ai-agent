package org.ecangi.agent.e2e

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File
import java.io.FileOutputStream

/** Save a real emulator framebuffer for every important UI transition. */
object EmulatorEvidence {
    @Volatile private var current: String = "unknown"
    fun begin(testName: String) { current = testName.replace(Regex("[^A-Za-z0-9_-]"), "_") }
    fun capturePixels(step: String, bitmap: Bitmap) {
        try {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val dir = requireNotNull(context.getExternalFilesDir("ignacio-ui-screenshots"))
            check(dir.isDirectory || dir.mkdirs())
            val label = step.replace(Regex("[^A-Za-z0-9_-]"), "_")
            FileOutputStream(File(dir, "${current}_${label}.png")).use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
        } finally { bitmap.recycle() }
    }

    fun capture(step: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var shot: Bitmap? = null
        for (attempt in 1..3) {
            instrumentation.waitForIdleSync()
            // The app may be idle before the new frame reaches the screen; wait for the display too.
            runCatching { instrumentation.uiAutomation.waitForIdle(300L, 3_000L) }
            Thread.sleep(250L)
            shot = instrumentation.uiAutomation.takeScreenshot()
            if (shot != null) break
            Thread.sleep(500L)
        }
        capturePixels(step, requireNotNull(shot) { "Emulator screenshot capture failed after 3 attempts: $step" })
    }
}

class ScreenshotOnFailure : TestWatcher() {
    override fun starting(description: Description) { EmulatorEvidence.begin(description.methodName) }
    override fun failed(e: Throwable, description: Description) {
        runCatching {
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            // Do not wait for a busy UI to become idle after a timeout.
            EmulatorEvidence.capturePixels("99_failure", checkNotNull(automation.takeScreenshot()))
        }.onFailure {
            android.util.Log.w("EagleTestEvidence", "Failure frame unavailable: ${it.javaClass.simpleName}")
        }
    }
}
