package org.ecangi.agent.e2e

import android.app.Notification
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeHolds
import org.ecangi.agent.iaaa.notice.NoticeIdentity
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeLedger
import org.ecangi.agent.iaaa.notice.NoticeOutcome
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.NoticeResult
import org.ecangi.agent.iaaa.notice.NoticeRules
import org.ecangi.agent.iaaa.notice.NoticeState
import org.ecangi.agent.iaaa.notice.Notices
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Simulate the exact observed OS shedding, without disabling Android's protection or depending on its quota. */
@RunWith(AndroidJUnit4::class)
class NoticeGenerationDeviceTest : InstrumentationBase() {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val notice = Notice(NoticeKind.TASKS, "synthetic-generation:${UUID.randomUUID()}",
        "Synthetic", "Prior body", NoticePlace.CHAT, occasion = "test")
    private fun actualBody(): String? = manager.activeNotifications
        .firstOrNull { it.tag == NoticeIdentity.tag(notice.key) && it.id == notice.id }
        ?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
    private fun awaitBody(body: String) {
        val end = System.currentTimeMillis() + 10_000
        while (actualBody() != body && System.currentTimeMillis() < end) Thread.sleep(100)
        assertEquals(body, actualBody())
    }
    private fun <T> withDroppedUpdate(action: (Notice, NoticeLedger.Row) -> T): T {
        try {
            assertEquals(NoticeOutcome.POSTED, Notices.post(app, notice).outcome)
            awaitBody(notice.body)
            val old = requireNotNull(NoticeLedger.of(app).row(notice.key))
            val next = notice.copy(body = "Current body")
            val row = Notices.record(next, NoticeRules.mark(next.title, next.body, next.occasion),
                NoticeResult(NoticeOutcome.POSTED), System.currentTimeMillis()).copy(token = UUID.randomUUID().toString())
            assertNotEquals(old.token, row.token)
            // The ledger advanced but Android still displays the old occurrence; equivalent to a shed update.
            assertTrue(NoticeLedger.of(app).put(row))
            assertEquals(notice.body, actualBody())
            return action(next, row)
        } finally {
            Notices.withdraw(app, notice.key, notice.id)
        }
    }
    @Test fun aStaleVisibleGenerationCannotCertifyTheNewOccurrenceAsRepeated() {
        withDroppedUpdate { next, _ ->
            assertEquals("Old generation was not the new occurrence", NoticeOutcome.POSTED, Notices.post(app, next).outcome)
            awaitBody(next.body)
        }
    }
    @Test fun recoveryOfAnUnobservedCurrentGenerationIsNotBlockedByTheStaleOne() {
        withDroppedUpdate { next, row ->
            NoticeHolds.restore(app, setOf(row.token))
            try {
                awaitBody(next.body)
            } catch (error: Throwable) {
                runCatching {
                    val snapshot = Notices.generations(app)
                    val latest = NoticeLedger.of(app).row(row.key)
                    android.util.Log.i("EAGLE_NOTICE_BOUNDARY", "RESTORE_FAILED " +
                        "snapshotAvailable=${snapshot != null} currentObserved=${Notices.observed(row, snapshot)} " +
                        "sameToken=${latest?.token == row.token} posted=${latest?.state == NoticeState.POSTED} " +
                        "oldBody=${actualBody() == notice.body} currentBody=${actualBody() == next.body}")
                }
                throw error
            }
            assertEquals(row.token, NoticeLedger.of(app).row(row.key)?.token)
            assertEquals(NoticeState.POSTED, NoticeLedger.of(app).row(row.key)?.state)
        }
    }
    @Test fun restorationRetainsCurrentGenerationWhenAndroidIsUnderEnqueuePressure() {
        withDroppedUpdate { next, row ->
            val noiseTag = "synthetic-notice-pressure"
            val noiseId = 90601
            val channel = org.ecangi.agent.iaaa.QuietHours.silent(app, Notices.channel(app, NoticeKind.TASKS))
            try {
                repeat(60) { index ->
                    manager.notify(noiseTag, noiseId, Notification.Builder(app, channel)
                        .setSmallIcon(android.R.drawable.ic_popup_sync)
                        .setContentTitle("Synthetic test pressure")
                        .setContentText("Update " + index).setOnlyAlertOnce(true).build())
                }
                android.util.Log.i("EAGLE_NOTICE_BOUNDARY",
                    "PRESSURE_BEFORE tag=" + NoticeIdentity.tag(row.key) + " id=" + row.id +
                        " oldBody=" + (actualBody() == notice.body))
                NoticeHolds.restore(app, setOf(row.token))
                try {
                    awaitBody(next.body)
                } finally {
                    val snapshot = Notices.generations(app)
                    val latest = NoticeLedger.of(app).row(row.key)
                    android.util.Log.i("EAGLE_NOTICE_BOUNDARY",
                        "PRESSURE_AFTER observed=" + Notices.observed(row, snapshot) +
                            " sameToken=" + (latest?.token == row.token) +
                            " oldBody=" + (actualBody() == notice.body) +
                            " currentBody=" + (actualBody() == next.body))
                }
                assertEquals(row.token, NoticeLedger.of(app).row(row.key)?.token)
                assertEquals(NoticeState.POSTED, NoticeLedger.of(app).row(row.key)?.state)
            } finally {
                manager.cancel(noiseTag, noiseId)
            }
        }
    }
    @Test fun anExactVisibleGenerationIsRecordedButAnOlderOneNeverCertifiesIt() {
        withDroppedUpdate { next, row ->
            assertFalse(Notices.observed(row, Notices.generations(app)))
            assertEquals(Notices.UNCONFIRMED, NoticeLedger.of(app).row(row.key)?.reason)
            assertEquals(NoticeOutcome.POSTED, Notices.post(app, next).outcome)
            awaitBody(next.body)
            val current = requireNotNull(NoticeLedger.of(app).row(row.key))
            assertNotEquals(row.token, current.token)
            assertTrue(Notices.observed(current, Notices.generations(app)))
            NoticeHolds.reconcile(app, row.key, current.token)
            assertEquals(Notices.PRESENTED, NoticeLedger.of(app).row(row.key)?.reason)
        }
    }
    @Test fun genuineReminderCanRecoverButCancelledOfferCannotBeResurrected() {
        val store = org.ecangi.agent.iaaa.schedule.ScheduledWorker.store(app)
        val entry = store.add(false, java.time.LocalDateTime.now().withSecond(0).withNano(0).toString(), "Synthetic reminder")
        assertNotNull(store.update(entry.id) { it.copy(enabled = false, offer = entry.occasion) })
        try {
            withDroppedUpdate { _, row ->
                val reminder = row.copy(kind = NoticeKind.REMINDER, place = NoticePlace.REMINDER,
                    about = entry.id, occasion = entry.occasion)
                assertTrue(NoticeLedger.of(app).put(reminder))
                assertNotNull(NoticeHolds.back(app, reminder))
                // Drive the same bounded, debounced request route that Notices.post uses.
                // The direct internal reconcile call bypasses Android rate-sensitive scheduling.
                org.ecangi.agent.iaaa.notice.NoticeCare.requested(reminder.key, reminder.token)
                awaitBody(reminder.body)
                val cancelled = reminder.copy(token = UUID.randomUUID().toString(), body = "Cancelled reminder")
                assertTrue(NoticeLedger.of(app).put(cancelled))
                assertNotNull(store.update(entry.id) { it.copy(offer = "", enabled = false) })
                assertNull(NoticeHolds.back(app, cancelled))
                NoticeHolds.reconcile(app, cancelled.key, cancelled.token)
                assertEquals(reminder.body, actualBody())
                assertEquals(Notices.UNCONFIRMED, NoticeLedger.of(app).row(cancelled.key)?.reason)
            }
        } finally {
            store.update(entry.id) { it.copy(offer = "", enabled = false) }
        }
    }
}
