package org.ecangi.agent.e2e

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/** Invoked one method at a time, with a host-driven reboot and passive observation between methods. */
@RunWith(AndroidJUnit4::class)
class D2ScheduleRebootAcceptanceTest {
    @get:Rule val permission = GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)

    @Test fun armBeforeReboot() {
        val app = app()
        val store = ScheduledWorker.store(app)
        assertTrue(ScheduledWorker.notificationsAllowed(app))
        val due = LocalDateTime.now().plusSeconds(90).withSecond(0).withNano(0).plusMinutes(1)
        val dueMillis = due.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val enabled = store.add(false, due.toString(), "D2 system reboot enabled")
        val cancelled = store.add(false, due.toString(), "D2 system reboot cancelled")
        assertTrue((enabled.id.hashCode() and Int.MAX_VALUE) != (cancelled.id.hashCode() and Int.MAX_VALUE))
        ScheduledWorker.plan(app, enabled)
        ScheduledWorker.plan(app, cancelled)
        val disabled = requireNotNull(store.update(cancelled.id) { it.copy(enabled = false) })
        ScheduledWorker.plan(app, disabled)
        val fixture = JSONObject().put("id", enabled.id).put("cancelled", cancelled.id).put("due", dueMillis)
            .put("notification_id", enabled.id.hashCode() and Int.MAX_VALUE)
        fixtureFile(app).writeText(fixture.toString())
        assertTrue(requireNotNull(store.get(enabled.id, requireCurrent = true)).enabled)
        assertFalse(requireNotNull(store.get(cancelled.id, requireCurrent = true)).enabled)
    }

    @Test fun inspectAfterHostObservedNotification() {
        val app = app()
        val fixture = JSONObject(fixtureFile(app).readText())
        val enabled = fixture.getString("id")
        val cancelled = fixture.getString("cancelled")
        val manager = app.getSystemService(NotificationManager::class.java)
        val store = ScheduledWorker.store(app)
        try {
            val actual = requireNotNull(manager.activeNotifications.singleOrNull { it.id == fixture.getInt("notification_id") })
            assertTrue(actual.postTime >= fixture.getLong("due"))
            assertEquals("D2 system reboot enabled",
                actual.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertFalse(manager.activeNotifications.any { it.id == (cancelled.hashCode() and Int.MAX_VALUE) })
            val result = requireNotNull(store.get(enabled, requireCurrent = true))
            assertFalse(result.enabled)
            assertFalse(result.missed)
            assertTrue(result.lastRun.isNotBlank())
            val disabled = requireNotNull(store.get(cancelled, requireCurrent = true))
            assertFalse(disabled.enabled)
            assertTrue(disabled.lastRun.isBlank())
            println("D2_REBOOT_EVIDENCE due=${fixture.getLong("due")} posted=${actual.postTime}")
        } finally {
            manager.cancel(fixture.getInt("notification_id"))
            fixtureFile(app).delete()
        }
    }

    private fun app() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private fun fixtureFile(app: Context) = File(app.filesDir, "d2_reboot_test_fixture.json")
}
