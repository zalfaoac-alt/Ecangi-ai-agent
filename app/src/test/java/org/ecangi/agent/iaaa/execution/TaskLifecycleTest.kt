package org.ecangi.agent.iaaa.execution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Corrective register B01 / F01 / F02 / F07: one meaning for each phase across the three task engines. */
class TaskLifecycleTest {
    @Test fun everyPhoneStateHasAPhaseAndTheTerminalOnesAreMarked() {
        TaskMachine.State.values().forEach { TaskLifecycle.ofPhone(it) }
        assertEquals(TaskPhase.WAITING_OWNER, TaskLifecycle.ofPhone(TaskMachine.State.WAITING_FOR_APPROVAL))
        assertEquals(TaskPhase.GOAL_DONE, TaskLifecycle.ofPhone(TaskMachine.State.COMPLETED))
        assertTrue(TaskPhase.GOAL_DONE.terminal && TaskPhase.FAILED.terminal && TaskPhase.CANCELLED.terminal)
        assertFalse(TaskPhase.RUNNING.terminal)
    }

    @Test fun voiceStatesMapAndAnUnknownNameIsRefused() {
        assertEquals(TaskPhase.FAILED, TaskLifecycle.ofVoice("TIMED_OUT"))
        assertEquals(TaskPhase.GOAL_DONE, TaskLifecycle.ofVoice("COMPLETED"))
        assertEquals(TaskPhase.RUNNING, TaskLifecycle.ofVoice("CANCELLING"))
        assertThrows(IllegalArgumentException::class.java) { TaskLifecycle.ofVoice("SOMETHING") }
    }

    @Test fun aResultWithoutProofIsWaitingForHimNotDone() {
        assertEquals(TaskPhase.WAITING_OWNER, TaskLifecycle.ofPhone(TaskMachine.State.AWAITING_CONFIRMATION))
    }

    @Test fun completedIsOnlyShownAsDoneWhenCheckedOrAcceptedByHim() {
        assertFalse(TaskLifecycle.isDone(TaskPhase.GOAL_DONE, verified = false, ownerAccepted = false))
        assertTrue(TaskLifecycle.isDone(TaskPhase.GOAL_DONE, verified = false, ownerAccepted = true))
        assertFalse(TaskLifecycle.isDone(TaskPhase.RUNNING, verified = true, ownerAccepted = true))
    }

    /** Audit F01: every phone state has a shared phase, so the two engines can be compared. */
    @Test fun everyPhoneStateHasASharedPhase() {
        val phases = TaskMachine.State.values().map { TaskLifecycle.ofPhone(it) }.toSet()
        assertEquals(TaskPhase.values().toSet(), phases)                       // every phase is reached, none is orphaned
        assertFalse(TaskLifecycle.isDone(TaskPhase.GOAL_DONE, verified = false, ownerAccepted = false))
        assertTrue(TaskLifecycle.isDone(TaskPhase.GOAL_DONE, verified = false, ownerAccepted = true))
        assertEquals(TaskPhase.RUNNING, TaskLifecycle.ofVoice("CANCELLING"))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { TaskLifecycle.ofVoice("NO_SUCH") }
    }
}
