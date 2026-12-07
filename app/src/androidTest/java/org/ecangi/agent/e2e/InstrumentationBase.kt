package org.ecangi.agent.e2e

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.work.WorkManager
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.junit.After
import org.junit.Rule
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.test.StandardTestDispatcher
import org.ecangi.agent.cleanv2.CleanChatActivity

/** Test-only hooks must be cleared even after a failing assertion or screenshot. */
abstract class InstrumentationBase {
    // Run inside the activity rule (order 2), while the app window is still present.
    @get:Rule(order = 3) val failureScreenshots = ScreenshotOnFailure()
    @get:Rule(order = 0) val resetAppState = ResetAppStateRule()
    @get:Rule(order = 1) val grantNotifications: GrantPermissionRule =
        GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)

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
        } catch (failure: Throwable) {
            FirstFailureEvidence.record("junit-after-cancel-work-stop", failure)
            throw failure
        } finally {
            ModelProviderFactory.modelOverride = null
            ModelProviderFactory.readWebToolOverride = null
        }
    }
}

class ResetAppStateRule : org.junit.rules.ExternalResource() {
    override fun before() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        // Must match ChatHistoryManager.FILE_NAME; the check below fails loudly if it changes.
        listOf("chat_sessions.json", "chat_sessions.json.bak", "chat_sessions.json.new")
            .forEach { java.io.File(app.filesDir, it).delete() }
        listOf("background_tasks.json", "background_tasks.json.bak")
            .forEach { java.io.File(app.filesDir, it).delete() }
        check(org.ecangi.agent.iaaa.BackgroundTaskStore(app.filesDir).list().isEmpty()) {
            "Background tasks were not reset before the test"
        }
        app.getSharedPreferences("ignacio_minimal_chat", 0).edit().clear().commit()
        check(org.ecangi.agent.cleanv2.ChatHistoryManager.loadSessions(app).isEmpty()) {
            "Chat history was not reset before the test"
        }
    }
}

/**
 * Compose's v1 test rule runs effects on UnconfinedTestDispatcher: a LaunchedEffect or collectAsState
 * resumes on whichever worker thread completed it (an approval published on Dispatchers.IO), unlike the
 * app, where effects run on the main thread. Queue them so Compose's test clock runs them on the main
 * thread, as BackgroundTaskEndToEndTest already does and as the v2 test APIs do by default.
 */
@OptIn(ExperimentalTestApi::class)
fun eagleComposeRule() = createAndroidComposeRule<CleanChatActivity>(effectContext = StandardTestDispatcher())
