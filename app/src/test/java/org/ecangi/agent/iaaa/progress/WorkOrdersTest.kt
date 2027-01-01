package org.ecangi.agent.iaaa.progress

import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.BackgroundTaskStore.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class WorkOrdersTest {
    @Test fun onlyWorkThatIsWaitingOrRunningTakesOrders() {
        assertFalse(WorkOrders.running(null))
        assertEquals(setOf(State.QUEUED, State.RUNNING), State.entries.filter {
            WorkOrders.running(BackgroundTaskStore.Task("x", it, emptyList())) }.toSet())
    }

    @Test fun everyAnswerSaysSomethingElse() {
        val all = WorkOrders.Answer.entries.map { WorkOrders.words(it, WorkLog.Wish.CHANGE) }
        assertEquals(all.size, all.toSet().size)
        assertNotEquals(WorkOrders.words(WorkOrders.Answer.TAKEN, WorkLog.Wish.CHANGE),
            WorkOrders.words(WorkOrders.Answer.TAKEN, WorkLog.Wish.FINISH))
    }
}
