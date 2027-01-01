package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class ProactiveTest {
    private val today = LocalDate.of(2026, 12, 12)   // Saturday

    @Test fun theMorningNoteListsTodaysRemindersAndDueOrLateProjectActions() {
        val reminders = listOf(
            ScheduleStore.Entry("1", false, "2026-12-12T10:00", "Meeting with Sami"),
            ScheduleStore.Entry("2", false, "2026-12-13T10:00", "Not today"),
            ScheduleStore.Entry("3", true, "07:30", "Walk"),
            ScheduleStore.Entry("4", true, "09:00", "Weekdays only", days = "1,2,3,4,5"))
        val action = { text: String, due: String -> ProjectStore.Entry(text, "action", text, 0, due) }
        val project = ProjectStore.Project("p", "Eagle", "agent", "", ProjectStore.Stage.DRAFT,
            ProjectStore.Status.ACTIVE,
            listOf(action("Phone test", "2026-12-12"), action("Backup check", "2026-12-10"),
            action("Later", "2026-12-20"),
                action("Tomorrow item", "2026-12-13")), emptyList(), 0)
        val lines = org.ecangi.agent.cleanv2.speaking("ar") { Proactive.brief(reminders, listOf(project), today) }
        assertEquals(listOf("⏰ 7:30 AM — Walk", "⏰ 10:00 AM — Meeting with Sami"), lines.filter { it.startsWith("⏰") })
        assertTrue(lines.contains("📌 Eagle: Phone test (اليوم)"))
        assertTrue(lines.contains("📌 Eagle: Backup check (متأخر)"))
        assertTrue(lines.contains("📌 Eagle: Tomorrow item (غداً)"))
        assertTrue(lines.none { it.contains("Later") || it.contains("Not today") || it.contains("Weekdays") })
    }

    @Test fun nothingToSayMeansNoNoteAndTheNoteRunsNearEightInTheMorning() {
        assertTrue(Proactive.brief(emptyList(), emptyList(), today).isEmpty())
        assertEquals(60L, Proactive.delayUntilMorning(LocalDateTime.of(2026, 12, 12, 7, 0)).toMinutes())
        assertEquals(23 * 60L, Proactive.delayUntilMorning(LocalDateTime.of(2026, 12, 12, 9, 0)).toMinutes())
    }

    @Test fun blockedNotificationIsNotMarkedSuccessful() {   // GPT L4-F16, L4-F17
        assertTrue(Proactive.deliverable(true, android.app.NotificationManager.IMPORTANCE_DEFAULT))
        assertTrue(Proactive.deliverable(true, null))
        assertFalse(Proactive.deliverable(false, android.app.NotificationManager.IMPORTANCE_DEFAULT))
        assertFalse(Proactive.deliverable(true, android.app.NotificationManager.IMPORTANCE_NONE))
    }
}
