package org.ecangi.agent.e2e

import android.app.NotificationManager
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeLedger
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.NoticeSettings
import org.ecangi.agent.iaaa.notice.NoticeSound
import org.ecangi.agent.iaaa.notice.NoticeState
import org.ecangi.agent.iaaa.notice.Notices
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime

/** NTF-02 and NTF-07 on the real screen: a tap opens the thing itself, and his choices are kept. */
@RunWith(AndroidJUnit4::class)
class NoticePlacesAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val manager get() = app.getSystemService(NotificationManager::class.java)

    private fun tap(what: Notice) {
        val notice = what.copy(occasion = System.nanoTime().toString())
        Notices.post(app, notice)
        compose.waitUntil(10_000) { manager.activeNotifications.any { it.id == notice.id } }
        manager.activeNotifications.first { it.id == notice.id }.notification.contentIntent.send()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }

    private fun appears(tag: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun aReminderOpensItselfWithItsWholeTextAndIsWrittenDownAsOpened() {
        val store = ScheduledWorker.store(app)
        val entry = store.add(false, LocalDateTime.now().plusHours(4).withSecond(0).withNano(0).toString(),
            "Synthetic reminder text")
        try {
            tap(Notice(NoticeKind.REMINDER, "test:open", "t", "b", NoticePlace.REMINDER, entry.id))
            appears("eagle-notice-reminder")
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText("Synthetic reminder text")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(10_000) { NoticeLedger.of(app).row("test:open")?.state == NoticeState.OPENED }
        } finally {
            store.update(entry.id) { it.copy(enabled = false) }
        }
    }

    @Test fun aTaskNoticeOpensTheTasksAndAMorningNoteItsList() {
        tap(Notice(NoticeKind.TASKS, "test:task", "t", "b", NoticePlace.TASK, "none"))
        appears("eagle-long-task-dialog")
        compose.activityRule.scenario.recreate()
        tap(Notice(NoticeKind.TASKS, "test:morning", "t", "b", NoticePlace.MORNING))
        appears("eagle-notice-text")
    }

    @Test fun theSettingsAreInTheSettingsScreenAndAChoiceIsKept() {
        NoticeSettings.set(app, NoticeKind.TASKS, NoticeSound.SOUND)
        compose.onNodeWithTag("eagle-menu").performClick()
        compose.onNodeWithTag("drawer-settings").performScrollTo().performClick()
        compose.onNodeWithTag("drawer-notices").performScrollTo().performClick()
        appears("eagle-notice-settings")
        EmulatorEvidence.capture("notice_settings")
        try {
            compose.onNodeWithTag("eagle-notice-TASKS").performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(NoticeSound.SILENT, NoticeSettings.sound(app, NoticeKind.TASKS))
            EmulatorEvidence.capture("notice_settings_kinds")
        } finally {
            NoticeSettings.set(app, NoticeKind.TASKS, NoticeSound.SOUND)
        }
    }
}
