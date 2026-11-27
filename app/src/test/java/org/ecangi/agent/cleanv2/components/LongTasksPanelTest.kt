package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.*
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
        assertEquals(State.values().size, State.values().map(::longTaskStateLabel).toSet().size + 1)   // CREATED and PLANNED share one
    }

    @Test fun theApprovalLineSaysWhatHeAllows() {
        fun task(tool: String) = ExecutionStore.Task("t", "g", "o", State.WAITING_FOR_APPROVAL,
            listOf(ExecutionStore.Step("s", "احفظ التقرير", tool, "{}", "c")))
        assertTrue(approvalLine(task("save_to_file")).contains("موافقة واحدة لكل الخطوات"))
        assertTrue(approvalLine(task("dial")).contains("لهذه العملية فقط"))
        assertTrue(approvalLine(task("find_contact")).contains("وجودك"))
        assertTrue(approvalLine(task("dial")).contains("التفاصيل كاملة: {}"))     // he sees all of what will actually run
    }
}
