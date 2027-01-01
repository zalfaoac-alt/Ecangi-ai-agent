package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeLedger
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.NoticeState
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskNoticesTest {
    private fun row(key: String, state: NoticeState = NoticeState.POSTED) =
        NoticeLedger.Row(key, NoticeKind.NEEDS_YOU, 1, "m", state, at = 100, place = NoticePlace.TASK)
    private fun task(updated: Long, confirmed: Boolean = false) =
        ExecutionStore.Task("t1", "g", "o", State.WAITING_FOR_APPROVAL, emptyList(),
            updated = updated, resultConfirmed = confirmed)
    private fun old(rows: List<NoticeLedger.Row>, tasks: List<ExecutionStore.Task>,
        goals: List<GoalStore.Goal> = emptyList()) =
        TaskNotices.old(rows, tasks, goals).map { it.key }

    @Test fun aDecisionIsAnAlertAndAResultIsInformation() {
        assertEquals(NoticeKind.NEEDS_YOU, TaskNotices.kind(State.WAITING_FOR_APPROVAL))
        assertEquals(NoticeKind.NEEDS_YOU, TaskNotices.kind(State.OUTCOME_UNKNOWN))
        assertEquals(NoticeKind.TASKS, TaskNotices.kind(State.COMPLETED))
    }

    @Test fun aNoticeGoesWhenItsTaskMovedOn() {
        val rows = listOf(row("exec:t1"))
        assertEquals(emptyList<String>(), old(rows, listOf(task(updated = 90))))
        assertEquals(listOf("exec:t1"), old(rows, listOf(task(updated = 101))))
        assertEquals(listOf("exec:t1"), old(rows, emptyList()))
        assertEquals(emptyList<String>(), old(listOf(row("exec:t1", NoticeState.OPENED)), emptyList()))
    }

    @Test fun aConfirmedResultAndASettledGoalNoLongerAsk() {
        val rows = listOf(row("confirm:t1"), row("goal:g1"))
        val waiting = GoalStore.Goal("g1", "x", status = GoalStore.Status.REVIEW)
        assertEquals(emptyList<String>(), old(rows, listOf(task(200)), listOf(waiting)))
        assertEquals(listOf("confirm:t1", "goal:g1"),
            old(rows, listOf(task(200, confirmed = true)), listOf(waiting.copy(status = GoalStore.Status.DONE))))
    }
}
