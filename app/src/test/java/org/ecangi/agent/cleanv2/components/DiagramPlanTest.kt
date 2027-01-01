package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagramPlanTest {
    @Test fun boxesOfOneRowNeverTouchAndRowsAreCentred() {
        val (size, places) = DiagramPlan.place(listOf(0, 1, 1),
            listOf(DiagramPlan.Size(100, 40), DiagramPlan.Size(80, 30), DiagramPlan.Size(60, 50)), 20, 44)
        assertEquals(DiagramPlan.Size(160, 134), size)
        assertEquals(30f, places[0].left)
        assertEquals(20f, places[2].left - places[1].right)
        assertEquals(84f, places[1].top)
    }
}
