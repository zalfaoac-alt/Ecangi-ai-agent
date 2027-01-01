package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.composio.ComposioToolFixtures.call
import org.ecangi.agent.iaaa.composio.ComposioToolFixtures.owner
import org.ecangi.agent.iaaa.composio.ComposioToolFixtures.ready
import org.ecangi.agent.iaaa.composio.ComposioToolFixtures.request
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ComposioExecutionToolMoreTest {
    @Test fun withoutARunOrASessionApprovalNothingRuns() {
        val args = request("SOME_TOOL")
        assertEquals("PERMISSION_DENIED", call(args, owner()))
        val plain = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = true
        }
        assertEquals("PERMISSION_DENIED", call(args, ComposioRun(plain) + owner()))
    }

    @Test fun anAbsentUnattendedStoppedOrUnresolvedTurnIsRefused() {
        val args = request("SOME_TOOL")
        val approval = SessionToolApproval()
        assertEquals("PERMISSION_DENIED", call(args, ComposioRun(approval)))
        assertEquals("PERMISSION_DENIED", call(args, ComposioRun(approval) + PhoneIntents.Owner("  ", "")))
        assertEquals("PERMISSION_DENIED", call(args, ComposioRun(approval) + owner() + PhoneIntents.Unattended))
        assertEquals("PERMISSION_DENIED", call(args, ready(), stopped = true))
        val unresolved = ComposioRun(approval)
        unresolved.markUnresolved()
        assertEquals("PERMISSION_DENIED", call(args, unresolved + owner()))
    }

    @Test fun malformedSlugsAndArgumentsAreInvalid() {
        assertEquals("INVALID_ARGUMENT", call(request(null), ready()))
        assertEquals("INVALID_ARGUMENT", call(request(5), ready()))
        assertEquals("INVALID_ARGUMENT", call(request("bad slug!"), ready()))
        assertEquals("INVALID_ARGUMENT", call(request("SOME_TOOL", null), ready()))
        assertEquals("INVALID_ARGUMENT", call(request("SOME_TOOL", JSONObject().put("x", "a".repeat(9_000))), ready()))
    }

    @Test fun extraKeysAndReservedSlugsAreInvalid() {
        assertEquals("INVALID_ARGUMENT", call(request("SOME_TOOL").put("extra", 1), ready()))
        assertEquals("INVALID_ARGUMENT", call(request("COMPOSIO_SEARCH_TOOLS"), ready()))
        assertEquals("INVALID_ARGUMENT", call(request("composio_manage_connections"), ready()))
    }
}
