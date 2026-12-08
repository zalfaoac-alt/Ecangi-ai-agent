package org.ecangi.agent.e2e

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.util.Log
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

/** Invoked one method at a time, with a host-driven time zone change and passive observation between methods. */
@RunWith(AndroidJUnit4::class)
class D2ScheduleTimezoneAcceptanceTest {
    @get:Rule val permission = GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)

    @Test fun armBeforeTimezoneChange() {
        val app = app()
        val store = ScheduledWorker.store(app)
        assertTrue(ScheduledWorker.notificationsAllowed(app))
        val oldZone = ZoneId.of("Etc/UTC")
        assertEquals(oldZone, ZoneId.systemDefault())
        assertTrue(app.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
        val due = LocalDateTime.now().plusMinutes(30).withSecond(0).withNano(0)
        val dueMillis = due.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val enabled = store.add(false, due.toString(), "D2 system timezone enabled")
        val cancelled = store.add(false, due.toString(), "D2 system timezone cancelled")
        assertTrue((enabled.id.hashCode() and Int.MAX_VALUE) != (cancelled.id.hashCode() and Int.MAX_VALUE))
        ScheduledWorker.plan(app, enabled)
        ScheduledWorker.plan(app, cancelled)
        val disabled = requireNotNull(store.update(cancelled.id) { it.copy(enabled = false) })
        ScheduledWorker.plan(app, disabled)
        val fixture = JSONObject().put("id", enabled.id).put("cancelled", cancelled.id).put("due", dueMillis)
            .put("notification_id", enabled.id.hashCode() and Int.MAX_VALUE)
            .put("new_due", due.atZone(ZoneId.of("Asia/Dubai")).toInstant().toEpochMilli())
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
            assertEquals(ZoneId.of("Asia/Dubai"), ZoneId.systemDefault())
            assertTrue("Post must follow the adjusted due time", actual.postTime >= fixture.getLong("new_due"))
            assertTrue("Post must precede the old UTC deadline", actual.postTime < fixture.getLong("due"))
            assertEquals("D2 system timezone enabled",
                actual.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertFalse(manager.activeNotifications.any { it.id == (cancelled.hashCode() and Int.MAX_VALUE) })
            val result = requireNotNull(store.get(enabled, requireCurrent = true))
            assertFalse(result.enabled)
            assertFalse(result.missed)
            assertTrue(result.lastRun.isNotBlank())
            val disabled = requireNotNull(store.get(cancelled, requireCurrent = true))
            assertFalse(disabled.enabled)
            assertTrue(disabled.lastRun.isBlank())
            Log.i("D2Timezone", "D2_TIMEZONE_EVIDENCE oldDue=${fixture.getLong("due")} " +
                "newDue=${fixture.getLong("new_due")} posted=${actual.postTime}")
        } finally {
            manager.cancel(fixture.getInt("notification_id"))
            fixtureFile(app).delete()
        }
    }

    private fun app() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private fun fixtureFile(app: Context) = File(app.filesDir, "d2_timezone_test_fixture.json")
}
