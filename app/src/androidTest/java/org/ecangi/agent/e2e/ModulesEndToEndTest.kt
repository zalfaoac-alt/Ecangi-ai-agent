package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ModulesEndToEndTest : InstrumentationBase() {
    @get:org.junit.Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    private fun lastToggle(): androidx.compose.ui.test.SemanticsNodeInteraction {
        val all = compose.onAllNodes(isToggleable())
        val count = all.fetchSemanticsNodes().size
        check(count > 0) { "No toggleable node found" }
        return all[count - 1].performScrollTo()
    }

    private fun fixtureModule(id: String) = object : AgentModule {
        override val id = id
        override val name = "Test HIGH module $id"
        override val description = "Local test fixture operations only"
        override val risk = ModuleRisk.HIGH
        override val androidPermissions = emptyList<String>()
        override val tools = emptyList<NativeTool>()
        override val toolPermissions = emptyMap<String, ToolPermission>()
        var started = false
        override fun start() { started = true }
        override fun stop() { started = false }
    }
    private fun registry() = ModuleRegistry.forApp(InstrumentationRegistry.getInstrumentation()
        .targetContext.applicationContext)
    private fun awaitText(text: String) {
        compose.waitUntil(30_000L) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
    private fun openModules() {
        compose.onNodeWithTag("eagle-menu").performClick(); compose.onNodeWithTag("drawer-settings").performClick()
        EmulatorEvidence.capture("01_settings_open")
        compose.onNodeWithTag("settings-modules").performScrollTo().performClick()
        awaitText(tr("إيقاف كل الوحدات"))
        EmulatorEvidence.capture("02_modules_open")
    }

    @Test fun highRiskModuleRequiresConfirmationAndStopAllAppearsInAudit() {
        val id = "fixture.high.${System.nanoTime()}"
        val module = fixtureModule(id)
        registry().register(module)
        openModules()
        lastToggle().assertIsOff()
        lastToggle().performClick()
        awaitText(tr("تأكيد تفعيل %s", module.name))
        EmulatorEvidence.capture("03_high_risk_confirmation_prompt")
        assertFalse(registry().isEnabled(id))
        compose.onNodeWithText(tr("إلغاء")).performClick()
        assertFalse(registry().isEnabled(id))
        EmulatorEvidence.capture("04_activation_cancelled")
        lastToggle().performClick()
        awaitText(tr("تأكيد تفعيل %s", module.name))
        compose.onNodeWithText(tr("موافق")).performClick()
        awaitText(tr("إيقاف كل الوحدات"))
        assertTrue(registry().isEnabled(id))
        EmulatorEvidence.capture("05_activated_after_confirmation")
        compose.onNodeWithText(tr("إيقاف كل الوحدات")).performScrollTo().performClick()
        assertFalse(registry().isEnabled(id))
        lastToggle().assertIsOff()
        EmulatorEvidence.capture("06_all_modules_disabled")
        compose.onNodeWithText(tr("سجل الإجراءات")).performScrollTo().performClick()
        awaitText(tr("إيقاف جميع الوحدات"))
        EmulatorEvidence.capture("07_audit_stop_all_visible")
    }

    @Test fun activityRecreatePreservesModuleSettingsAndStoredTask() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val id = "fixture.persist.${System.nanoTime()}"
        registry().register(fixtureModule(id))
        assertTrue(registry().setEnabled(id, true, confirmed = true))
        val store = BackgroundTaskStore(app.filesDir)
        val unique = "PERSIST-${System.nanoTime()}"
        val task = store.create(listOf("$unique: verify checkpoint"))
        val step = requireNotNull(store.begin(task.id, "fixture-worker"))
        val citation = BackgroundTaskStore.Citation(FakeReadWebTool.TEXT_A,
            FakeReadWebTool.TEXT_A, "123e4567-e89b-12d3-a456-426614174000")
        assertTrue(store.complete(task.id, "fixture-worker", step.id,
            BackgroundTaskStore.Verified(listOf(citation), 0)))
        openModules()
        assertTrue(registry().isEnabled(id))
        EmulatorEvidence.capture("03_state_before_recreate")
        compose.activityRule.scenario.recreate()
        assertTrue(registry().isEnabled(id))
        assertEquals(BackgroundTaskStore.State.COMPLETED, store.get(task.id)?.state)
        EmulatorEvidence.capture("04_activity_recreated")
        openModules()
        assertTrue(registry().isEnabled(id))
        EmulatorEvidence.capture("05_module_state_after_recreate")
        compose.onNodeWithText(tr("إغلاق")).performClick()
        // UI-13 replaced the old settings dialog (Cancel) with a full-screen settings page.
        // Close the same owner-facing screen through its real navigation button.
        compose.onNodeWithTag("eagle-settings").assertIsDisplayed()
        compose.onNodeWithTag("eagle-settings-close").assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithTag("eagle-settings").assertDoesNotExist()
        compose.onNodeWithTag("eagle-menu").performClick(); compose.onNodeWithTag("drawer-background-tasks").performClick()
        awaitText(unique)
        awaitText(tr("المهام المكتملة"))
        EmulatorEvidence.capture("06_completed_task_after_recreate")
    }
}
