package org.ecangi.agent.iaaa.projects

import org.ecangi.agent.iaaa.projects.ProjectStore.ActionState
import org.ecangi.agent.iaaa.projects.ProjectStore.Status
import org.ecangi.agent.iaaa.schedule.ReminderLinks
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** ACT-R01: what he decided on one phone survives a restore of another phone's backup, and the other way round. */
class ProjectMergeTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store(name: String) = ProjectStore(File(tmp.root, name))
    private fun backup(s: ProjectStore) = JSONArray().apply { s.all().forEach { put(ProjectStore.encode(it)) } }
    private val a by lazy { store("a.json") }
    private val b by lazy { store("b.json") }
    private val project by lazy { a.create("مشروع", "هدف", now = 1).id }
    private val action by lazy { a.addEntry(project, "action", "اتصل بالمورّد", now = 2)!!.id }
    private fun both() { action; b.mergeFrom(backup(a)) }
    private fun join() { val fromA = backup(a); a.mergeFrom(backup(b)); b.mergeFrom(fromA) }
    private fun of(s: ProjectStore) = s.all().single()

    @Test fun aLaterReopeningByHimStillReopens() {
        both(); a.setStatus(project, Status.CLOSED, now = 3); join()
        b.setStatus(project, Status.ACTIVE, now = 5); a.setState(project, "كلام لاحق", now = 9); join()
        assertEquals(Status.ACTIVE, of(a).status); assertEquals(Status.ACTIVE, of(b).status)
    }

    @Test fun bothPhonesEndWithTheSameDecisionsAndNothingIsLost() {
        both()
        a.setState(project, "كلام الهاتف الأول", now = 3); a.setStatus(project, Status.PAUSED, now = 4)
        b.setState(project, "كلام الهاتف الثاني", now = 6); b.addEntry(project, "risk", "تأخر الشحن", now = 7)
        b.setStage(project, ProjectStore.Stage.APPROVED, now = 8); a.addEntry(project, "note", "ملاحظة", now = 9)
        join()
        listOf(of(a), of(b)).forEach { p ->
            assertEquals("كلام الهاتف الثاني", p.state); assertEquals(Status.PAUSED, p.status)
            assertEquals(ProjectStore.Stage.APPROVED, p.stage)
            assertTrue("the words that gave way are kept with their date", (3L to "كلام الهاتف الأول") in p.history)
            assertEquals(setOf("اتصل بالمورّد", "تأخر الشحن", "ملاحظة"), p.entries.map { it.text }.toSet())
        }
        assertEquals("the same backup again changes nothing", 0, a.mergeFrom(backup(b)))
    }

    @Test fun anActionDoneOnOnePhoneAndCancelledOnTheOtherFollowsHisLaterWord() {
        both()
        a.markAction(project, action, ActionState.CANCELLED, now = 3);
            b.markAction(project, action, ActionState.VERIFIED, now = 5); join()
        assertEquals(ActionState.VERIFIED, of(a).entries.single().state);
            assertEquals(ActionState.VERIFIED, of(b).entries.single().state)
    }

    @Test fun aRecordFromBeforeDatesWereKeptNeverReopensOrRevives() {
        both(); a.setStatus(project, Status.CLOSED, now = 3);
            a.markAction(project, action, ActionState.CANCELLED, now = 3)
        b.setState(project, "كلام لاحق", now = 8)
        fun old(s: ProjectStore) = backup(s).apply {
            getJSONObject(0).apply { listOf("state_at", "stage_at", "status_at").forEach(::remove)
                getJSONArray("entries").getJSONObject(0).remove("state_at") }
        }
        val c = store("c.json"); c.mergeFrom(old(a)); c.mergeFrom(old(b))
        listOf(a.apply { mergeFrom(old(b)) }, c).forEach {
            assertEquals(Status.CLOSED, of(it).status); assertEquals(ActionState.CANCELLED,
                of(it).entries.single().state)
            assertEquals("كلام لاحق", of(it).state)
        }
    }

    /** What a reminder tied to a cancelled action, or to an action of a closed project, does after the restore. */
    @Test fun aReminderOfACancelledActionStaysSilentAfterTheRestore() {
        both(); a.markAction(project, action, ActionState.CANCELLED, now = 3); b.setState(project, "كلام لاحق", now = 4)
        a.mergeFrom(backup(b))
        val reminder = ScheduleStore.Entry("r", false, "2026-12-27T09:00", "ذكّر",
            about = ReminderLinks.ACTION + action)
        assertTrue(ReminderLinks.finished(reminder, ReminderLinks.Things(projects = a.all())))
    }
}
