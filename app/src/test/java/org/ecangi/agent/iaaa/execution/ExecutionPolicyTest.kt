package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.ExecutionPolicy.Level
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.*
import org.junit.Test

class ExecutionPolicyTest {
    private fun step(tool: String, approvedAt: Long? = null) = ExecutionStore.Step("s", "t", tool, "{}", "", approvedAt = approvedAt)
    private fun task(approvedAt: Long? = null) = ExecutionStore.Task("t", "g", "o", State.PLANNED, listOf(step("web_search")), approvedAt = approvedAt)

    @Test fun levelsFollowTheOwnersRule() {
        assertEquals(Level.READ, ExecutionPolicy.levelOf("web_search"))
        assertEquals(Level.READ, ExecutionPolicy.levelOf("read_calendar"))
        assertEquals(Level.FREE, ExecutionPolicy.levelOf("save_to_file"))
        assertEquals(Level.FREE, ExecutionPolicy.levelOf("set_alarm"))
        assertEquals(Level.PER_OPERATION, ExecutionPolicy.levelOf("compose_message"))
        assertEquals(Level.FREE, ExecutionPolicy.levelOf("screen_tap"))
        assertEquals(Level.PER_OPERATION, ExecutionPolicy.levelOf("forget"))
        assertNull(ExecutionPolicy.levelOf("delete_everything"))
    }

    @Test fun onlyOutwardOrPersonalActionsWaitForTheOwnersButton() {
        assertFalse(ExecutionPolicy.needsOwnerConfirmation("web_search"))
        assertFalse(ExecutionPolicy.needsOwnerConfirmation("open_app"))
        assertFalse(ExecutionPolicy.needsOwnerConfirmation("set_alarm"))
        assertFalse(ExecutionPolicy.needsOwnerConfirmation("screen_tap"))
        assertFalse(ExecutionPolicy.needsOwnerConfirmation("save_to_file"))
        assertTrue(ExecutionPolicy.needsOwnerConfirmation("compose_message"))
        assertTrue(ExecutionPolicy.needsOwnerConfirmation("dial"))
        assertTrue(ExecutionPolicy.needsOwnerConfirmation("forget"))
        assertTrue(ExecutionPolicy.needsOwnerConfirmation("delete_everything"))
    }

    @Test fun approvalIsOncePerTaskForReversibleAndPerStepForTheRest() {
        assertFalse(ExecutionPolicy.needsApproval(task(), step("web_search")))
        assertFalse(ExecutionPolicy.needsApproval(task(), step("save_to_file")))
        assertTrue(ExecutionPolicy.needsApproval(task(), step("dial")))
        val t = task(approvedAt = 1).let { it.copy(approvedPlan = ExecutionPolicy.planHash(it)) }
        assertFalse(ExecutionPolicy.needsApproval(t, step("save_to_file")))
        assertTrue(ExecutionPolicy.needsApproval(t, step("dial")))                               // task approval is not enough
        val dial = step("dial", approvedAt = 2).let { it.copy(approvedHash = ExecutionPolicy.stepHash(it)) }
        assertFalse(ExecutionPolicy.needsApproval(t, dial, now = 3))
        assertTrue(ExecutionPolicy.needsApproval(t, step("unknown_tool", approvedAt = 2), now = 3))
    }

    @Test fun anApprovalCoversExactlyWhatHeSawAndOnlyForAWhile() {
        val dial = ExecutionStore.Step("s", "اتصل بريتا", "dial", "{\"number\":\"70123456\"}", "c", approvedAt = 1_000)
            .let { it.copy(approvedHash = ExecutionPolicy.stepHash(it)) }
        val t = task(approvedAt = 1)
        assertFalse(ExecutionPolicy.needsApproval(t, dial, now = 2_000))
        assertTrue(ExecutionPolicy.needsApproval(t, dial.copy(args = "{\"number\":\"71999999\"}"), now = 2_000))   // another recipient
        assertTrue(ExecutionPolicy.needsApproval(t, dial.copy(tool = "compose_message"), now = 2_000))                  // another operation
        assertTrue(ExecutionPolicy.needsApproval(t, dial, now = 1_000 + ExecutionPolicy.PER_OPERATION_VALID_MS + 1))   // expired
        val other = ExecutionStore.Step("s2", "اتصل بسامي", "dial", "{\"number\":\"03111111\"}", "c", approvedAt = 1_000, approvedHash = dial.approvedHash)
        assertTrue(ExecutionPolicy.needsApproval(t, other, now = 2_000))                                              // reused approval
        val planned = task(approvedAt = 1).let { it.copy(approvedPlan = ExecutionPolicy.planHash(it)) }
        val grown = planned.copy(steps = planned.steps + step("dial"))                                                // the task was expanded
        assertTrue(ExecutionPolicy.needsApproval(grown, step("dial")))
    }

    @Test fun nobodyWatchingMeansReadingOnly() {
        assertTrue(ExecutionPolicy.backgroundAllowed("web_search"))
        assertFalse(ExecutionPolicy.backgroundAllowed("save_to_file")); assertFalse(ExecutionPolicy.backgroundAllowed("remember"))   // changes something: he is there
        assertTrue(ExecutionPolicy.backgroundAllowed("youtube_video"))
        assertFalse(ExecutionPolicy.backgroundAllowed("read_contacts")); assertFalse(ExecutionPolicy.backgroundAllowed("find_contact"))
        assertFalse(ExecutionPolicy.backgroundAllowed("screen_tap")); assertFalse(ExecutionPolicy.backgroundAllowed("set_alarm"))
        assertFalse(ExecutionPolicy.backgroundAllowed("forget")); assertFalse(ExecutionPolicy.backgroundAllowed("dial"))
    }
}
