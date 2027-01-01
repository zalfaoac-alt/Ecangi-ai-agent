package org.ecangi.agent.iaaa.progress

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkPaceTest {
    @Test fun fiveSevenOrTenMinutesAndSevenUntilHeChooses() {
        assertEquals(7, WorkPace.read(0))
        assertEquals(listOf(7, 10, 5), listOf(5, 7, 10).map(WorkPace::next))
    }
}
