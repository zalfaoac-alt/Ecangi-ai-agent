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
    fun capture(step: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val dir = requireNotNull(context.getExternalFilesDir("ignacio-ui-screenshots"))
        check(dir.isDirectory || dir.mkdirs())
        val label = step.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot()) {
            "Emulator screenshot capture failed"
        }
        try {
            FileOutputStream(File(dir, "${current}_${label}.png")).use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
        } finally { bitmap.recycle() }
    }
}

class ScreenshotOnFailure : TestWatcher() {
    override fun starting(description: Description) { EmulatorEvidence.begin(description.methodName) }
    override fun failed(e: Throwable, description: Description) {
        runCatching { EmulatorEvidence.capture("99_failure") }
    }
}
