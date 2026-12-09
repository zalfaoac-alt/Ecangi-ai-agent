package org.ecangi.agent.e2e

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/** Host changes the real wall clock; all deliveries are passive while no instrumentation is running. */
@RunWith(AndroidJUnit4::class)
class D2DailyWallClockAcceptanceTest {
    @get:Rule val permission = GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)

    @Test fun armOrdinaryDailySlot() {
        val app = app()
        assertEquals("Dedicated standard-package clock fixture only", "org.ignacio.aiagent", app.packageName)
        assertEquals("Etc/UTC", ZoneId.systemDefault().id)
        assertTrue(ScheduledWorker.notificationsAllowed(app))
        assertTrue(app.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
        // Real AlarmManager → WorkManager and notification, but no model/provider request.
        ScreenPolicy.attach(app)
        ScreenPolicy.stopAll(byOwner = true)
        assertTrue(app.getSharedPreferences("eagle_stop", Context.MODE_PRIVATE).edit().putBoolean("stopped", true).commit())
        val due = LocalDateTime.now().plusMinutes(1).withSecond(0).withNano(0)
        val e = ScheduledWorker.store(app).add(true, due.toLocalTime().toString(), "D2 synthetic daily rollback")
        fixtureFile(app).writeText(JSONObject().put("id", e.id).put("due_local", due.toString())
            .put("due_epoch", due.atZone(ZoneId.systemDefault()).toEpochSecond())
            .put("notification_id", e.id.hashCode() and Int.MAX_VALUE).toString())
        ScheduledWorker.plan(app, e)
    }

    @Test fun recordFirstDeliveryAndClearNotification() {
        val app = app()
        val f = fixture(app)
        val due = LocalDateTime.parse(f.getString("due_local"))
        val state = requireNotNull(ScheduledWorker.store(app).get(f.getString("id"), requireCurrent = true))
        val manager = app.getSystemService(NotificationManager::class.java)
        val notice = manager.activeNotifications.single { it.id == f.getInt("notification_id") }
        assertEquals("skipped_stopped", state.lastStatus)
        assertEquals(due.toLocalDate().toString(), state.lastDailyDate)
        assertTrue(notice.postTime >= f.getLong("due_epoch") * 1000)
        fixtureFile(app).writeText(f.put("first_run", state.lastRun).put("first_post_ms", notice.postTime).toString())
        manager.cancel(notice.id)
    }

    @Test fun repeatedMinuteHasNoDeliveryOrNewExecutionRecord() {
        val app = app()
        val f = fixture(app)
        val due = LocalDateTime.parse(f.getString("due_local"))
        val state = requireNotNull(ScheduledWorker.store(app).get(f.getString("id"), requireCurrent = true))
        val now = LocalDateTime.now()
        assertEquals(due.toLocalDate(), now.toLocalDate())
        assertTrue(now.isAfter(due.plusSeconds(25)))
        assertNull(app.getSystemService(NotificationManager::class.java).activeNotifications
            .singleOrNull { it.id == f.getInt("notification_id") })
        assertEquals(f.getString("first_run"), state.lastRun)
        assertEquals(due.toLocalDate().toString(), state.lastDailyDate)
        assertEquals(due.plusDays(1), ScheduledWorker.nextRun(state, now))
        Log.i("D2DailyWallClock", "D2_ROLLBACK_NO_REPLAY")
    }

    @Test fun nextDateStillDelivers() {
        val app = app()
        val f = fixture(app)
        val due = LocalDateTime.parse(f.getString("due_local")).plusDays(1)
        val store = ScheduledWorker.store(app)
        val id = f.getString("id")
        val state = requireNotNull(store.get(id, requireCurrent = true))
        val manager = app.getSystemService(NotificationManager::class.java)
        val notice = manager.activeNotifications.single { it.id == f.getInt("notification_id") }
        assertEquals("skipped_stopped", state.lastStatus)
        assertEquals(due.toLocalDate().toString(), state.lastDailyDate)
        assertTrue(notice.postTime >= (f.getLong("due_epoch") + 86400L) * 1000)
        Log.i("D2DailyWallClock", "D2_NEXT_DATE_DELIVERED")
        manager.cancel(notice.id)
        ScheduledWorker.plan(app, requireNotNull(store.update(id) { it.copy(enabled = false) }))
        fixtureFile(app).delete()
    }

    private fun app() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private fun fixture(app: Context) = JSONObject(fixtureFile(app).readText())
    private fun fixtureFile(app: Context) = File(app.filesDir, "d2_daily_wall_clock_fixture.json")
}
