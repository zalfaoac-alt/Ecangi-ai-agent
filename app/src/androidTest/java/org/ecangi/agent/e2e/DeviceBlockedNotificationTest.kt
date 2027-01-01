package org.ecangi.agent.e2e

import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.cognitive.Proactive
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** Requires a disposable installed app, not the owner's phone or notification settings. */
@RunWith(AndroidJUnit4::class)
class DeviceBlockedNotificationTest : InstrumentationBase() {
    @Test fun blockedMorningNotificationIsNeverRecordedAsSent() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        ScreenPolicy.attach(app)
        ScreenPolicy.resume(byOwner = true)
        val prefs = app.getSharedPreferences("eagle_proactive", 0)
        val manager = app.getSystemService(NotificationManager::class.java)
        val today = LocalDate.now().toString()
        val store = ScheduledWorker.store(app)
        val reminder = store.add(true, "09:30", "Synthetic morning note")
        // The short note speaks only when the written brief is stopped, so this test stops it for its own time.
        val brief = prefs.getString("brief_day", null)?.let(store::get)
        try {
            brief?.let { was -> store.update(was.id) { it.copy(enabled = false) } }
            assertTrue(prefs.edit().remove("sent").remove("blocked").commit())
            manager.createNotificationChannel(NotificationChannel("eagle_morning", "Eagle morning note", NotificationManager.IMPORTANCE_NONE))
            assertEquals("The test needs a blocked channel, not a mock", NotificationManager.IMPORTANCE_NONE,
                manager.getNotificationChannel("eagle_morning").importance)
            val worker = TestListenableWorkerBuilder<Proactive.Worker>(app).build()
            worker.doWork()
            assertEquals(today, prefs.getString("blocked", null))
            assertNotEquals(today, prefs.getString("sent", null))
            assertTrue(manager.activeNotifications.none { it.id == 7007 })
        } finally {
            brief?.let { was -> store.update(was.id) { it.copy(enabled = was.enabled) } }
            store.update(reminder.id) { it.copy(enabled = false) }
            WorkManager.getInstance(app).cancelUniqueWork("eagle-morning-note").result.get()
            manager.deleteNotificationChannel("eagle_morning")
            prefs.edit().remove("sent").remove("blocked").commit()
        }
    }
}
