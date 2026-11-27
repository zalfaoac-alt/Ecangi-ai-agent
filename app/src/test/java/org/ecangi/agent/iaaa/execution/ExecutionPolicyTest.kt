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
        assertEquals(Level.REVERSIBLE, ExecutionPolicy.levelOf("save_to_file"))
        assertEquals(Level.REVERSIBLE, ExecutionPolicy.levelOf("set_alarm"))
        assertEquals(Level.PER_OPERATION, ExecutionPolicy.levelOf("compose_message"))
        assertEquals(Level.PER_OPERATION, ExecutionPolicy.levelOf("screen_tap"))
        assertEquals(Level.PER_OPERATION, ExecutionPolicy.levelOf("forget"))
        assertNull(ExecutionPolicy.levelOf("delete_everything"))
    }

    @Test fun approvalIsOncePerTaskForReversibleAndPerStepForTheRest() {
        assertFalse(ExecutionPolicy.needsApproval(task(), step("web_search")))
        assertTrue(ExecutionPolicy.needsApproval(task(), step("save_to_file")))
        assertFalse(ExecutionPolicy.needsApproval(task(approvedAt = 1), step("save_to_file")))
        assertTrue(ExecutionPolicy.needsApproval(task(approvedAt = 1), step("dial")))          // task approval is not enough
        assertFalse(ExecutionPolicy.needsApproval(task(approvedAt = 1), step("dial", approvedAt = 2)))
        assertTrue(ExecutionPolicy.needsApproval(task(approvedAt = 1), step("unknown_tool", approvedAt = 2)))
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
