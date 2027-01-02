package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DragToMoveTest {
    @Test fun aSmallMovementIsATap() {
        assertTrue(DragToMove.isTap(5f, -7f))
        assertFalse(DragToMove.isTap(40f, 0f))
    }

    @Test fun endAnchoredButtonsFollowTheFinger() {
        assertEquals(110, DragToMove.next(10, -100f, endAnchored = true))  // finger moves left
        assertEquals(300, DragToMove.next(200, 100f, endAnchored = false)) // finger moves down
        assertEquals(0, DragToMove.next(10, 100f, endAnchored = true))     // never past the edge
    }
}
