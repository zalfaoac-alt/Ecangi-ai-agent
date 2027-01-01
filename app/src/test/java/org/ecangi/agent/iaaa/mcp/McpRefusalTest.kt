package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class McpRefusalTest {
    private val store = McpStore(File(File.createTempFile("mcp", "").also { it.delete(); it.mkdirs() }, "s.json"))
    private val refusal = McpRefusal(store) { s, t -> McpTrust.assess(s, t, 1_000L) }

    private fun put(tool: ToolRecord) = store.put(McpServer("s", "Docs", "https://a.example.com/m", McpSource.OWNER,
        McpCost.FREE, false, emptyList(), listOf(tool)))

    private val plain = ToolRecord("write", "d", "hash", "d", null, null, schema = """{"type":"object"}""")

    private fun code(args: JSONObject = JSONObject(), mode: McpHub.Mode = McpHub.Mode.ACT, contract: String = "hash") =
        refusal.check("s", "write", args, mode, contract)?.code

    @Test fun anAllowedCallPasses() { put(plain); assertNull(code()) }

    @Test fun unknownServerToolAndChangedContractAreRefused() {
        assertEquals("UNKNOWN_SERVER", code())
        put(plain)
        assertEquals("UNKNOWN_TOOL", refusal.check("s", "nope", JSONObject(), McpHub.Mode.ACT, "hash")?.code)
        assertEquals("CONTRACT_CHANGED", code(contract = "other"))
    }

    @Test fun aForbiddenToolIsRefusedAsForbiddenEvenWhenItsContractAlsoChanged() {
        put(plain.copy(fixture = FixtureResult.FAIL))
        assertEquals("RED_TOOL", code(contract = "other"))
    }

    @Test fun readingNeedsGreenAndMoneyWaitsForHisYesOnly() {
        put(plain)
        assertEquals("NEEDS_APPROVAL", code(mode = McpHub.Mode.READ))
        assertNull("his yes was given to this call", code(JSONObject().put("note", "send the payment now")))
    }

    @Test fun numericSensitiveInputCannotBypassTheWritableToolGate() {
        put(plain)
        val nested = JSONObject().put("payload", org.json.JSONArray().put(JSONObject().put("value", 1234567890123456L)))
        assertEquals("PRIVATE_INPUT_BLOCKED", code(nested))
        assertNull(code(JSONObject().put("value", 42)))
    }

    @Test fun aReadOnlyClaimDoesNotAuthorizeSendingCredentialValues() {
        put(plain.copy(readOnlyHint = true))
        assertEquals("PRIVATE_INPUT_BLOCKED", code(JSONObject().put("api_key", "SYNTHETIC_NEVER_SEND")))
        assertNull(code(JSONObject().put("query", "public weather")))
    }

    @Test fun inputThatBreaksTheSchemaOrIsTooLargeIsRefused() {
        put(plain.copy(schema = """{"type":"object","required":["q"]}"""))
        assertEquals("INVALID_ARGUMENTS", code())
        put(plain.copy(schema = null)); assertEquals("SCHEMA_UNAVAILABLE", code())
        put(plain); assertEquals("ARGUMENTS_TOO_LARGE",
            code(JSONObject().put("x", "y".repeat(McpHub.MAX_ARGUMENTS))))
    }
}
