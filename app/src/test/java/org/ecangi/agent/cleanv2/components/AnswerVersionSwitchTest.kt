package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.AnswerVersions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerVersionSwitchTest {
    @Test fun aStepNeverLeavesTheVersionsThatExist() {
        val shown = ArrayList<Int>()
        val last = VersionSteps(AnswerVersions.Place(first = 1L, number = 3, count = 3)) { shown += it }
        assertEquals("3/3", last.shown)
        assertTrue(last.can(-1)); assertFalse(last.can(1))
        last.go(1); last.go(-1)
        assertEquals(listOf(2), shown)
    }
}
