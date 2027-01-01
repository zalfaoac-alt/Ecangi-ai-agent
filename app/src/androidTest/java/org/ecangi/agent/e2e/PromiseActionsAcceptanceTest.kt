package org.ecangi.agent.e2e

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.components.PromisesPresentation
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.schedule.ScheduleModule
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

private const val FIXTURE_ID_LENGTH = 16

@RunWith(AndroidJUnit4::class)
class PromiseActionsAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val app get() = compose.activity.applicationContext
    private val promiseStore get() = PromiseStore(app.filesDir)
    private val schedules get() = ScheduledWorker.store(app)
    private val beirut = ZoneId.of("Asia/Beirut")

    @Test fun viewMailDispatchesOnlyTheExactSourceThreadAndNeverRegistersAReminder() {
        val row = insertAndOpen()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val observed = AtomicReference<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_VIEW) return null
                observed.set(Intent(intent))
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            assertTrue(schedules.all().none { it.text == row.what })
            click(row, R.string.promises_view_mail)
            compose.waitUntil { observed.get() != null }
            val sent = checkNotNull(observed.get()) { "No source handoff reached Android" }
            assertEquals("https://mail.google.com/mail/#all/${row.sourceThreadId}", sent.dataString)
            assertEquals(Intent.ACTION_VIEW, sent.action)
            assertTrue(schedules.all().none { it.text == row.what })
        } finally {
            instrumentation.removeMonitor(monitor)
            promiseStore.setStatus(row.id, PromiseStatus.DISMISSED)
        }
    }

    @Test fun ownerPickerRegistersTheBeirutInstantOnceAndLinksTheActualAlarm() {
        val registry = ModuleRegistry.forApp(compose.activity)
        val wasEnabled = registry.isEnabled(ScheduleModule.ID)
        assertTrue(registry.setEnabled(ScheduleModule.ID, true, confirmed = true, byOwner = false))
        ScreenPolicy.resume()
        assertTrue("The fixture must begin without an owner Stop", !ScreenPolicy.stopped.get())
        val row = insertAndOpen()
        try {
            assertTrue(schedules.all().none { it.text == row.what })
            selectDefaultBeirutMinute(row)
            val selected = checkNotNull(row.due).atTime(9, 0)
            val key = selected.toString()
            compose.waitUntil(10_000) { !linkedId(row.id, key).isNullOrBlank() }
            val alarm = schedules.all().single { it.text == row.what }
            assertEquals(alarm.id, linkedId(row.id, key))
            val instant = selected.atZone(beirut).toInstant()
            val expected = LocalDateTime.ofInstant(instant, ZoneId.systemDefault())
            assertEquals(expected, LocalDateTime.parse(alarm.time))
            assertEquals(instant, alarm.pinnedInstant)
            assertTrue(alarm.alarmRegistration in setOf("exact", "inexact"))
            assertTrue(alarm.alarmRegisteredAt.isNotBlank())
            assertTrue(alarm.notificationStateAtRegistration.isNotBlank())
            val english = selected.format(DateTimeFormatter.ofPattern("EEE dd MMM uuuu, h:mm a", Locale.ENGLISH))
            // The link is saved before the confirmation is drawn: await what he sees, then check it.
            val confirmation = compose.onNodeWithText("$english (Asia/Beirut)", substring = true)
            compose.waitUntil(10_000) { confirmation.isDisplayed() }
            confirmation.assertIsDisplayed()
            selectDefaultBeirutMinute(row)
            // The native picker returns before the coroutine's IO reservation and refresh finish.
            // Await the actual visible duplicate-refusal banner, just as the first attempt awaits its link.
            val refusal = compose.onNode(hasTestTag("promises-notice") and
                hasText(app.getString(R.string.promises_reminder_unconfirmed), substring = true))
            compose.waitUntil(10_000) { refusal.isDisplayed() }
            refusal.assertIsDisplayed()
            assertEquals(listOf(alarm.id), schedules.all().filter { it.text == row.what }.map { it.id })
            assertEquals(alarm.id, linkedId(row.id, key))
        } finally {
            if (!wasEnabled) registry.setEnabled(ScheduleModule.ID, false, byOwner = false)
            schedules.all().filter { it.text == row.what }.forEach { alarm ->
                schedules.update(alarm.id) { it.copy(enabled = false) }?.let { ScheduledWorker.plan(app, it) }
            }
            promiseStore.setStatus(row.id, PromiseStatus.DISMISSED)
        }
    }

    @Test fun disabledScheduleCannotOpenThePickerOrWriteAnAlarm() {
        val registry = ModuleRegistry.forApp(compose.activity)
        val wasEnabled = registry.isEnabled(ScheduleModule.ID)
        assertTrue(registry.setEnabled(ScheduleModule.ID, false, byOwner = false))
        ScreenPolicy.resume()
        assertTrue("The fixture must begin without an owner Stop", !ScreenPolicy.stopped.get())
        val row = insertAndOpen()
        try {
            click(row, R.string.promises_remind)
            compose.onNodeWithText(app.getString(R.string.promises_module_unavailable), substring = true)
                .assertIsDisplayed()
            assertTrue(schedules.all().none { it.text == row.what })
            assertTrue(promiseStore.load().single { it.id == row.id }.reminderHistory.isEmpty())
        } finally {
            if (wasEnabled) registry.setEnabled(ScheduleModule.ID, true, confirmed = true, byOwner = false)
            promiseStore.setStatus(row.id, PromiseStatus.DISMISSED)
        }
    }

    private fun insertAndOpen(): PromiseRecord {
        // Letters only: a random hex run can look like a key or code to the privacy mask and made this fixture flaky.
        val id = UUID.randomUUID().toString().filter { it.isLetterOrDigit() }.take(FIXTURE_ID_LENGTH)
            .map { if (it.isDigit()) 'g' + it.digitToInt() else it }.joinToString("")
        val quote = "I will send report $id."
        val row = PromiseRecord(
            id, PromiseKind.OWED_BY_OWNER, "Android fixture", "fixture@example.test", quote,
            LocalDate.now(beirut).plusDays(2), "t$id", "m$id", quote, 1L, PromiseStatus.OPEN
        )
        assertEquals(1, promiseStore.merge(listOf(row)))
        compose.onNodeWithTag("eagle-menu").performClick()
        compose.onNodeWithTag("drawer-promises").performScrollTo().performClick()
        compose.waitUntil { compose.onAllNodes(hasTestTag("promises-loaded")).fetchSemanticsNodes().isNotEmpty() }
        // Our fixture is a legacy record. Other acceptance tests deliberately retain account-scoped
        // dismissed records; select the fixture's actual scope rather than assuming the first account.
        val scopes = PromisesPresentation.scopes(promiseStore.load())
        val legacy = app.getString(R.string.promises_legacy_account)
        if (scopes.size > 1) {
            compose.onNodeWithTag("promises-account-scope").performClick()
            compose.onNodeWithText(legacy).performClick()
        }
        compose.onNodeWithTag("promises-account-scope").assertTextContains(legacy)
        compose.onNodeWithTag("promises-list").performScrollToKey(id)
        compose.onNodeWithTag("promise-$id").assertIsDisplayed()
        return row
    }

    private fun click(row: PromiseRecord, resource: Int) = compose.onNode(
        hasText(app.getString(resource)) and hasAnyAncestor(hasTestTag("promise-${row.id}"))
    ).performClick()

    private fun selectDefaultBeirutMinute(row: PromiseRecord) {
        click(row, R.string.promises_remind)
        acceptNativePicker()
        acceptNativePicker()
    }

    private fun acceptNativePicker() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val info = automation.serviceInfo
        info.flags = info.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        automation.serviceInfo = info
        compose.waitUntil(5_000) {
            automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("android:id/button1")
                ?.singleOrNull()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        instrumentation.waitForIdleSync()
    }

    private fun linkedId(id: String, key: String) =
        promiseStore.load().single { it.id == id }.reminderHistory[key]
}
