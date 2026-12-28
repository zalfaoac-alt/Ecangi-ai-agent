package org.ecangi.agent.iaaa.composio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ComposioLinkStateTest {
    private fun app(account: String?, enabled: Boolean = true, noAuth: Boolean = false) = ComposioLinkState.of(
        JSONObject("""{"enabled":$enabled,"is_no_auth":$noAuth${account?.let { ""","connected_account":$it""" }.orEmpty()}}"""))
    private fun linked(status: String, disabled: Boolean = false) = app("""{"status":"$status","is_disabled":$disabled}""")

    @Test fun `every state the provider can report has one meaning`() {
        assertEquals("connected", linked("ACTIVE"))
        assertEquals("expired", linked("EXPIRED"))
        assertEquals("revoked", linked("REVOKED"))
        assertEquals("pending", linked("INITIATED"))
        assertEquals("not_connected", linked("FAILED"))
        assertEquals("not_connected", linked("ACTIVE", disabled = true))
        assertEquals("not_connected", app("null"))
        assertEquals("not_required", app(null, noAuth = true))
        assertEquals("unavailable", app(null, enabled = false))
    }

    @Test fun `what is not recognised is unknown and never connected`() {
        assertEquals("unknown", linked("SOMETHING_NEW"))
        assertEquals("unknown", app("{}"))
        assertEquals("unknown", app(null))
    }

    @Test fun `only an ended link carries a hint to renew it`() {
        assertNotNull(ComposioLinkState.hint(ComposioError.CONNECTION_EXPIRED))
        assertNotNull(ComposioLinkState.hint(ComposioError.CONNECTION_REVOKED))
        (ComposioError.entries - ComposioError.CONNECTION_EXPIRED - ComposioError.CONNECTION_REVOKED)
            .forEach { assertNull(ComposioLinkState.hint(it)) }
    }

    @Test fun reportedActiveStatusCannotTurnMalformedDisabledFlagIntoConnected() {
        val states = listOf("ACTIVE", "INITIATED", "INITIALIZING")
        val flags = listOf<Any?>(false, true, null, JSONObject.NULL, "false", "true", 0, 1)
        val bad = mutableListOf<String>()
        for (state in states) for (flag in flags) {
            val account = JSONObject().put("status", state)
            if (flag != null) account.put("is_disabled", flag)
            val expected = expectedState(state, flag)
            val actual = ComposioLinkState.ofAccount(account)
            if (actual != expected) bad += "$state/$flag->$actual, expected $expected"
        }
        assertEquals(emptyList<String>(), bad)
    }

    private fun expectedState(state: String, flag: Any?) = when (flag) {
        null, false -> if (state == "ACTIVE") "connected" else "pending"
        true -> "not_connected"
        else -> "unknown"
    }
}
