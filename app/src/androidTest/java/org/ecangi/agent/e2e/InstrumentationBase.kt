package org.ecangi.agent.e2e

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.work.WorkManager
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.junit.After
import org.junit.Rule

/** Test-only hooks must be cleared even after a failing assertion or screenshot. */
abstract class InstrumentationBase {
    @get:Rule val failureScreenshots = ScreenshotOnFailure()
    @get:Rule(order = 0) val resetAppState = ResetAppStateRule()
    @get:Rule(order = 1) val grantNotifications: GrantPermissionRule =
        GrantPermissionRule.grant(*NOTICES)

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

/** Before Android 13 a notice needs no permission, and asking for one the phone does not know is an error. */
private val NOTICES: Array<String> =
    if (android.os.Build.VERSION.SDK_INT >= 33) arrayOf(android.Manifest.permission.POST_NOTIFICATIONS) else emptyArray()

class ResetAppStateRule : org.junit.rules.ExternalResource() {
    override fun before() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        // Must match ChatHistoryManager.FILE_NAME; the check below fails loudly if it changes.
        listOf("chat_sessions.json", "chat_sessions.json.bak", "chat_sessions.json.new")
            .forEach { java.io.File(app.filesDir, it).delete() }
        // Memory unification: chat history lives in the vault, so the reset must clear its record too.
        org.ecangi.agent.iaaa.deepmemory.SecureJson.vault?.remove("chat_sessions.json")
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
