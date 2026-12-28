package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpJsonRpcTest {
    @Test fun aRequestCarriesIdMethodAndParams() {
        val json = JSONObject(McpJsonRpc.request(7, "tools/list", JSONObject().put("cursor", "c")))
        assertEquals("2.0", json.getString("jsonrpc")); assertEquals(7, json.getLong("id"))
        assertEquals("tools/list", json.getString("method"));
            assertEquals("c", json.getJSONObject("params").getString("cursor"))
    }

    @Test fun aNotificationHasNoId() {
        assertFalse(JSONObject(McpJsonRpc.notification("notifications/initialized")).has("id"))
    }

    @Test fun aPlainJsonReplyIsRead() {
        val reply = McpJsonRpc.reply("""{"jsonrpc":"2.0","id":3,"result":{"a":1}}""", 3)!!
        assertEquals(1, reply.result!!.getInt("a")); assertFalse(reply.failed)
    }

    @Test fun anEventStreamIsReadAndOtherMessagesAreIgnored() {
        val body = "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\n" +
            "data: {\"jsonrpc\":\"2.0\",\"id\":9,\"result\":{\"x\":1}}\n\n" +
            "data: {\"jsonrpc\":\"2.0\",\"id\":4,\"result\":{\"x\":2}}\n\n"
        assertEquals(2, McpJsonRpc.reply(body, 4)!!.result!!.getInt("x"))
    }

    @Test fun aDisconnectedEventWithoutTheBlankDelimiterIsNotACompletedReply() {
        val event = "data: {\"jsonrpc\":\"2.0\",\"id\":4,\"result\":{\"x\":2}}"
        assertNull(McpJsonRpc.reply(event, 4))
        assertNull(McpJsonRpc.reply(event + "\n", 4))
        assertNotNull(McpJsonRpc.reply(event + "\n\n", 4))
        assertNotNull(McpJsonRpc.reply(event + "\r\n\r\n", 4))
    }

    @Test fun aMalformedSecondOutcomeFieldCannotBeIgnoredAndPresentedAsSuccess() {
        assertNull(McpJsonRpc.reply("""{"jsonrpc":"2.0","id":4,"result":{"ok":true},"error":"bad"}""", 4))
        assertNull(McpJsonRpc.reply("""{"jsonrpc":"2.0","id":4,"result":{"ok":true},"error":null}""", 4))
        assertNull(McpJsonRpc.reply("""{"jsonrpc":"2.0","id":4,"result":"bad","error":{"code":-32601,"message":"no"}}""", 4))
    }

    @Test fun aReplyForAnotherIdIsNotMine() {
        assertNull(McpJsonRpc.reply("""{"jsonrpc":"2.0","id":5,"result":{}}""", 6))
    }

    @Test fun anErrorIsAFailureWithItsCode() {
        val reply = McpJsonRpc.reply("""{"jsonrpc":"2.0","id":1,"error":{"code":-32601,"message":"no"}}""", 1)!!
        assertTrue(reply.failed); assertEquals(-32601, reply.errorCode)
    }

    @Test fun garbageGivesNothing() {
        assertNull(McpJsonRpc.reply("<html>", 1)); assertNull(McpJsonRpc.reply("", 1))
    }

    @Test fun aMessageWithNeitherResultNorErrorIsNotAnAnswer() {
        assertNull(McpJsonRpc.reply("""{"jsonrpc":"2.0","id":7}""", 7))
        assertNull(McpJsonRpc.reply("""{"jsonrpc":"2.0","id":7,"result":"text"}""", 7))
    }
}
