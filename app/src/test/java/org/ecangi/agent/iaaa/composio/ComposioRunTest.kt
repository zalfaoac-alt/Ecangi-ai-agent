package org.ecangi.agent.iaaa.composio
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class ComposioRunTest {
    @Test fun reservationCanonicalizesArgumentsAndStopsAfterUnresolved() {
        val run = ComposioRun(DenyAllAuthorizations())
        assertTrue(run.reserve("tool", JSONObject().put("a",1).put("b",2)))
        assertFalse(run.reserve("tool", JSONObject().put("b",2).put("a",1)))
        run.markUnresolved()
        assertFalse(run.reserve("other", JSONObject()))
    }
}
