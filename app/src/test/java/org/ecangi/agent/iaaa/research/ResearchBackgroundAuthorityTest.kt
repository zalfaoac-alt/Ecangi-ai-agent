package org.ecangi.agent.iaaa.research

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A background research works only under the choices it was started with. */
class ResearchBackgroundAuthorityTest {
    private var stops = 0L
    private var forbidden = false
    private var choices = "a"
    private fun standing() = ResearchBackgroundAuthority.standing("a", { listOf(stops) }, { forbidden }) { choices }

    @Test fun itHoldsWhileNothingChanges() {
        val allowed = standing()
        assertTrue(allowed())
        assertTrue(allowed())
    }

    @Test fun aStopEndsTheRunningResearchEvenAfterTheServiceIsTurnedOnAgain() {
        val allowed = standing()
        stops++
        assertFalse(allowed())
        assertTrue("What starts after the Stop is a new permission", standing()())
    }

    @Test fun privateModeOrAnotherProviderChoiceEndsIt() {
        val allowed = standing()
        forbidden = true
        assertFalse(allowed())
        forbidden = false
        choices = "b"
        assertFalse(allowed())
    }
}
