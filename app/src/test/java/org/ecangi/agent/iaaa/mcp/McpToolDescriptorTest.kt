package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class McpToolDescriptorTest {
    private fun parse(o: JSONObject) = McpToolDescriptor.parse("s1", o)!!

    @Test fun missingAnnotationsStayUnknownNotFalse() {
        val t = parse(FakeMcpServer.tool("a")); assertNull(t.readOnlyHint); assertNull(t.destructiveHint)
        assertEquals("s1/a", t.key)
    }

    @Test fun claimedHintsAreKept() {
        val t = parse(FakeMcpServer.tool("a", readOnly = true, destructive = false))
        assertEquals(true, t.readOnlyHint); assertEquals(false, t.destructiveHint)
    }

    @Test fun badNamesAreDropped() {
        assertNull(McpToolDescriptor.parse("s1", JSONObject().put("name", "a b")))
        assertNull(McpToolDescriptor.parse("s1", JSONObject().put("name", "")))
        assertNull(McpToolDescriptor.parse("s1", JSONObject().put("name", "x".repeat(65))))
    }

    @Test fun theHashIgnoresKeyOrderButSeesEveryRealChange() {
        val a = parse(FakeMcpServer.tool("a", true, schema = JSONObject("""{"type":"object","properties":{"q":{"type":"string"},"n":{"type":"number"}}}""")))
        val b = parse(FakeMcpServer.tool("a", true, schema = JSONObject("""{"properties":{"n":{"type":"number"},"q":{"type":"string"}},"type":"object"}""")))
        assertEquals(a.contractHash, b.contractHash)
        val typeChanged = parse(FakeMcpServer.tool("a", true, schema = JSONObject("""{"type":"object","properties":{"q":{"type":"number"},"n":{"type":"number"}}}""")))
        val hintChanged = parse(FakeMcpServer.tool("a", false, schema = JSONObject("""{"type":"object","properties":{"q":{"type":"string"},"n":{"type":"number"}}}""")))
        assertNotEquals(a.contractHash, typeChanged.contractHash);
            assertNotEquals(a.contractHash, hintChanged.contractHash)
    }

    @Test fun aDescriptionEditChangesTheContractWhatTheOwnerApprovedIsWhatHeSaw() {
        val a = parse(FakeMcpServer.tool("a", description = "one"));
            val b = parse(FakeMcpServer.tool("a", description = "two"))
        assertNotEquals(a.contractHash, b.contractHash); assertNotEquals(a.descriptionHash, b.descriptionHash)
        assertEquals(a.contractHash, parse(FakeMcpServer.tool("a", description = "one")).contractHash)
    }

    @Test fun arrayOrderIsPartOfTheMeaning() {
        assertNotEquals(McpToolDescriptor.canonical(org.json.JSONArray("[1,2]")),
            McpToolDescriptor.canonical(org.json.JSONArray("[2,1]")))
    }

    /** A server that nests its description thousands deep must lose that tool, not end Eagle. */
    @Test fun aDescriptionNestedWithoutEndIsRefused() {
        fun nested(levels: Int): JSONObject = (1..levels).fold(JSONObject().put("type", "string")) { inner, _ ->
            JSONObject().put("type", "object").put("properties", JSONObject().put("a", inner)) }
        assertNull(McpToolDescriptor.parse("s1", FakeMcpServer.tool("a", schema = nested(5_000))))
        assertNotNull(McpToolDescriptor.parse("s1", FakeMcpServer.tool("a", schema = nested(8))))
    }
}
