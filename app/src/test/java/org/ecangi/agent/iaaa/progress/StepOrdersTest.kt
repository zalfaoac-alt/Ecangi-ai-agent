package org.ecangi.agent.iaaa.progress

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StepOrdersTest {
    @Test fun hisChangeReachesTheNextStepAndOtherOrdersDoNot() {
        assertEquals("step", StepOrders.changed("step", listOf(WorkLog.Order(1, WorkLog.Wish.FINISH, ""))))
        val told = StepOrders.changed("step", listOf(WorkLog.Order(1, WorkLog.Wish.CHANGE, "in euros")))
        assertTrue(told.startsWith("step\n") && "in euros" in told)
    }
}
