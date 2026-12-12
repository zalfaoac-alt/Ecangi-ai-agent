package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ComposioSituationTest {
    private fun kit(slug: String, connected: Boolean, enabled: Boolean = true) = ComposioClient.Toolkit(slug, enabled, false, connected)

    @Test fun onlyConnectedAppsAreNamedAndTheLiveReadIsReusedBriefly() {
        ComposioSituation.forget()
        var reads = 0
        val read = { reads++; listOf(kit("GMAIL", true), kit("slack", false), kit("notion", true, enabled = false),
            ComposioClient.Toolkit("exa", true, true, true)) }
        assertEquals(listOf("gmail"), ComposioSituation.connected(1_000, read))
        assertEquals(listOf("gmail"), ComposioSituation.connected(60_000, read))
        assertEquals(1, reads)
        ComposioSituation.connected(200_000, read)
        assertEquals(2, reads)
        ComposioSituation.forget()
    }

    @Test fun aFailedCheckClaimsNothing() {
        ComposioSituation.forget()
        assertNull(ComposioSituation.connected(1_000) { throw ComposioFailure(ComposioError.NETWORK) })
        val system = JSONArray().put(JSONObject().put("role", "system").put("content", "base"))
        assertEquals(system.toString(), ComposioSituation.attach(system, null).toString())
        assertEquals(system.toString(), ComposioSituation.attach(system, emptyList()).toString())
    }

    @Test fun theLineIsAddedAsItsOwnSystemMessage() {
        val system = JSONArray().put(JSONObject().put("role", "system").put("content", "base"))
        val out = ComposioSituation.attach(system, listOf("gmail"))
        assertEquals(2, out.length())
        assertEquals(1, system.length())
        val line = out.getJSONObject(1).getString("content")
        assertTrue(line.contains("gmail"))
        assertTrue(line.contains("composio_search"))
    }
}
