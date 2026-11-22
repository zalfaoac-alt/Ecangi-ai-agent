package org.ecangi.agent.e2e

import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.junit.After
import org.junit.Rule

/** Test-only hooks must be cleared even after a failing assertion or screenshot. */
abstract class InstrumentationBase {
    @get:Rule val failureScreenshots = ScreenshotOnFailure()

    fun useFake(mode: FakeModelProvider.Mode) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        app.getSharedPreferences("ignacio_background_notification", 0).edit()
            .putBoolean("asked", true).commit()
        ModelProviderFactory.modelOverride = { FakeModelProvider(mode) }
        ModelProviderFactory.readWebToolOverride = { FakeReadWebTool(it) }
    }

    @After fun tearDownTestOverrides() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        try {
            // Cancel WorkManager first so a worker never outlives its fake provider.
            WorkManager.getInstance(app).cancelAllWork().result.get()
            ModuleRegistry.activeOrNull()?.stopAll()
        } finally {
            ModelProviderFactory.modelOverride = null
            ModelProviderFactory.readWebToolOverride = null
        }
    }
}
