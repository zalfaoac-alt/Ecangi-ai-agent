package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovedAvatarPortraitTest {
    @Test fun onlyTheTwoApprovedAssetSlotsCanBeSelected() {
        assertEquals(ApprovedPortrait.LEO, ApprovedPortrait.MISHKA.next())
        assertEquals(ApprovedPortrait.MISHKA, ApprovedPortrait.LEO.next())
        assertEquals(2, ApprovedPortrait.entries.map { it.asset }.toSet().size)
        assertFalse(safePortraitBounds(1080, 2400))
        assertFalse(safePortraitBounds(-1, 400))
        assertTrue(safePortraitBounds(340, 400))
    }
}
