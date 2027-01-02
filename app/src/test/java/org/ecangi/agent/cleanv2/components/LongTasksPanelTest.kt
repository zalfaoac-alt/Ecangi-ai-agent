package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LongTasksPanelTest {
    @Test fun heCanAlwaysStopOrCancelALiveTaskAndOnlyApproveWhenAsked() {
        State.values().filterNot { it.terminal }.forEach { s ->
            val a = longTaskActions(s)
            if (s == State.WAITING_FOR_APPROVAL) assertEquals(listOf(LongTaskAction.APPROVE, LongTaskAction.DENY), a)
            else { assertTrue("$s", LongTaskAction.CANCEL in a); assertFalse(LongTaskAction.APPROVE in a) }
        }
        assertEquals(listOf(LongTaskAction.DELETE), longTaskActions(State.COMPLETED))
        assertEquals(listOf(LongTaskAction.RESUME, LongTaskAction.CANCEL), longTaskActions(State.PAUSED))
    }

    @Test fun everyStateHasAnArabicLabel() {
        // CREATED and PLANNED share one
        assertEquals(State.values().size, State.values().map(::longTaskStateLabel).toSet().size + 1)
    }

    @Test fun theApprovalLineSaysWhatHeAllows() {
        fun task(tool: String) = ExecutionStore.Task("t", "g", "o", State.WAITING_FOR_APPROVAL,
            listOf(ExecutionStore.Step("s", "احفظ التقرير", tool, "{}", "c")))
        fun allowed(tool: String) = speaking("ar") { approvalLine(task(tool)) }
        assertTrue(allowed("save_to_file").contains("موافقة واحدة لكل الخطوات"))
        assertTrue(allowed("dial").contains("لهذه العملية فقط"))
        assertTrue(allowed("find_contact").contains("وجودك"))
        assertTrue(allowed("dial").contains("لا تفاصيل إضافية"))     // he sees all of what will actually run
    }
    @Test fun theCompactStatusUsesOnlyDurableStateAndNeverCountsDuplicates() {
        fun task(id: String, state: State) = ExecutionStore.Task(id, "g", "o", state, emptyList())
        val active = task("a", State.RUNNING)
        assertEquals(LongTaskStatus(approvals = 1, active = 2, results = 3, uncertain = 1),
            longTaskStatus(listOf(active, active, task("q", State.QUEUED),
                task("permission", State.WAITING_FOR_APPROVAL), task("unknown", State.OUTCOME_UNKNOWN),
                task("one", State.COMPLETED), task("two", State.CANCELLED), task("three", State.FAILED),
                task("paused", State.PAUSED), task("planned", State.PLANNED))))
    }

    @Test fun groupedTaskApprovalShowsEveryCoveredOperationButNotUnrelatedPrivateSteps() {
        val task = ExecutionStore.Task("t", "g", "o", State.WAITING_FOR_APPROVAL, listOf(
            ExecutionStore.Step("s1", "مستند أول", "save_to_file", """{"filename":"one.txt"}""", "c"),
            ExecutionStore.Step("s2", "اتصال", "dial", """{"person":"not-approved"}""", "c"),
            ExecutionStore.Step("s3", "مستند ثان", "save_to_file", """{"filename":"two.txt"}""", "c")
        ))
        val shown = approvalLine(task)
        assertTrue(shown.contains("one.txt"))
        assertTrue(shown.contains("two.txt"))
        assertFalse(shown.contains("not-approved"))
    }

    @Test fun theTaskOfATappedNoticeComesFirst() {
        fun task(id: String, goal: String = "") = org.ecangi.agent.iaaa.execution.ExecutionStore.Task(
            id, "g", "o", org.ecangi.agent.iaaa.execution.TaskMachine.State.RUNNING, emptyList(), goalId = goal)
        val all = listOf(task("a"), task("b", "goal"), task("c"))
        org.junit.Assert.assertEquals(listOf("c", "a", "b"), focused(all, "c").map { it.id })
        org.junit.Assert.assertEquals(listOf("b", "a", "c"), focused(all, "goal").map { it.id })
        org.junit.Assert.assertEquals(all, focused(all, ""))
    }
}
