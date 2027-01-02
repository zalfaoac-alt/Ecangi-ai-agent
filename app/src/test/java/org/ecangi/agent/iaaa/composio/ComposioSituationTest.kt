package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposioSituationTest {
    private fun kit(slug: String, connected: Boolean, enabled: Boolean = true) =
        ComposioClient.Toolkit(slug, enabled, false, connected)

    @Test fun onlyConnectedAppsAreNamedAndTheLiveReadIsReusedBriefly() {
        ComposioSituation.forget()
        var reads = 0
        val read = { reads++; listOf(kit("GMAIL", true), kit("slack", false), kit("notion", true, enabled = false),
            ComposioClient.Toolkit("exa", true, true, true)) }
        assertEquals(listOf("gmail"), ComposioSituation.connected(1_000, read)?.connected)
        assertEquals(listOf("gmail"), ComposioSituation.connected(60_000, read)?.connected)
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
        assertEquals(system.toString(), ComposioSituation.attach(system,
            ComposioSituation.Apps(emptyList())).toString())
    }

    @Test fun theLineIsAddedAsItsOwnSystemMessage() {
        val system = JSONArray().put(JSONObject().put("role", "system").put("content", "base"))
        val out = ComposioSituation.attach(system, ComposioSituation.Apps(listOf("gmail")))
        assertEquals(2, out.length())
        assertEquals(1, system.length())
        val line = out.getJSONObject(1).getString("content")
        assertTrue(line.contains("gmail"))
        assertTrue(line.contains("composio_search"))
    }

    @Test fun anEndedLinkIsToldApartFromAnAppHeNeverLinked() {
        ComposioSituation.forget()
        fun ended(slug: String, state: String) = ComposioClient.Toolkit(slug, true, false, false, state)
        val apps = ComposioSituation.connected(1_000) { listOf(kit("gmail", true), kit("slack", false),
            ended("notion", "expired"), ended("drive", "revoked"), ended("gmail", "expired")) }!!
        assertEquals("a second, working account keeps the app usable", listOf("gmail"), apps.connected)
        assertEquals(listOf("drive", "notion"), apps.ended)
        val line = ComposioSituation.attach(JSONArray(), apps).getJSONObject(0).getString("content")
        assertTrue(line.contains("drive, notion") && line.contains("link ended"))
        assertFalse(line.contains("slack"))
        ComposioSituation.forget()
    }
}
