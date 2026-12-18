package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposioRunTest {
    private fun run() = ComposioRun(DenyAllAuthorizations())

    @Test fun theSameCallTwiceInOneTurnIsReservedOnlyOnceWhateverTheKeyOrder() {
        val r = run()
        assertTrue(r.reserve("SLUG", JSONObject().put("a", 1).put("b", 2)))
        assertFalse(r.reserve("SLUG", JSONObject().put("b", 2).put("a", 1)))
    }

    @Test fun nothingIsReservedAfterAnOutcomeIsUnknown() {
        val r = run()
        r.markUnresolved()
        assertTrue(r.unresolved)
        assertFalse(r.reserve("SLUG", JSONObject()))
    }

    @Test fun aLinkIsReservedOncePerToolkitAndDiscoveredSlugsAreCapped() {
        val r = run()
        assertTrue(r.reserveLink("Gmail"))
        assertFalse(r.reserveLink("gmail"))
        r.discovered((1..60).map { "S$it" })
        assertEquals(20, r.discovered().size)
    }
}
