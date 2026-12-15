package org.ecangi.agent.iaaa.composio

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailToolsTest {
    private val sent = mutableListOf<JSONObject>()
    private val execution = object : NativeTool {
        override val definition = ToolDefinition(ComposioExecutionTool.NAME, "fixture", JSONObject())
        override suspend fun execute(arguments: JSONObject): String { sent += arguments; return """{"success":true}""" }
    }
    private val tools = GmailTools(execution)

    @Test fun listRunsTheOneRealListingToolThroughTheComposioPath() = runBlocking {
        assertEquals("""{"success":true}""",
            tools.list.execute(JSONObject("""{"query":"from:ignace newer_than:7d","max_results":10}""")))
        val call = sent.single()
        assertEquals(GmailReadSummary.SLUG, call.getString("tool_slug"))
        val args = call.getJSONObject("arguments")
        assertEquals("from:ignace newer_than:7d", args.getString("query"))
        assertEquals(10, args.getInt("max_results"))
        assertFalse(args.getBoolean("include_payload"))
    }

    @Test fun openRunsTheMessageToolWithTheListedId() = runBlocking {
        tools.open.execute(JSONObject().put("message_id", "19b11732c1b578fd"))
        val call = sent.single()
        assertEquals(GmailReadSummary.MESSAGE_SLUG, call.getString("tool_slug"))
        assertEquals("19b11732c1b578fd", call.getJSONObject("arguments").getString("message_id"))
    }

    @Test fun threadRunsTheExactThreadReadThroughTheExistingConnector() = runBlocking {
        tools.thread.execute(JSONObject().put("thread_id", "thread_fixture"))
        val call = sent.single()
        assertEquals(GmailReadSummary.THREAD_SLUG, call.getString("tool_slug"))
        assertEquals("thread_fixture", call.getJSONObject("arguments").getString("thread_id"))
        assertTrue(tools.thread.execute(JSONObject().put("message_id", "message_fixture")).contains("INVALID_ARGUMENT"))
        assertEquals(1, sent.size)
    }

    @Test fun badArgumentsNeverReachComposio() = runBlocking {
        listOf(JSONObject(), JSONObject().put("max_results", 0), JSONObject().put("max_results", 21),
            JSONObject().put("max_results", 3).put("extra", 1), JSONObject().put("max_results", 3).put("query",
                "a\u0000b"))
            .forEach { assertTrue(tools.list.execute(it).contains("INVALID_ARGUMENT")) }
        listOf(JSONObject(), JSONObject().put("message_id", "Cloudflare email"), JSONObject().put("message_id", "abc"),
            JSONObject().put("message_id", "19b11732c1b578fd").put("x", 1))
            .forEach { assertTrue(tools.open.execute(it).contains("INVALID_ARGUMENT")) }
        assertTrue(sent.isEmpty())
    }

    @Test fun theModuleOffersThemWithTheSameApprovalRuleAsComposioExecute() {
        val module = ComposioModule({ true }, { emptyList() }, { emptyList() }, { "" }, { "owner" }, execution)
        val names = module.tools.map { it.definition.name }
        assertTrue(names.containsAll(listOf(GmailTools.LIST, GmailTools.OPEN, ComposioExecutionTool.NAME)))
        assertEquals(ToolPermission.NATIVE_PAYLOAD_APPROVAL, module.toolPermissions[GmailTools.LIST])
        assertEquals(ToolPermission.NATIVE_PAYLOAD_APPROVAL, module.toolPermissions[GmailTools.OPEN])
        assertEquals(GmailReadSummary.SLUG, GmailTools.slugOf(GmailTools.LIST, JSONObject()))
        assertEquals("X_Y", GmailTools.slugOf("composio_execute", JSONObject().put("tool_slug", "X_Y")))
    }

    @Test fun everyComposioModuleToolIsClassifiedByTheCentralGate() {
        // Production wraps every module tool in ActionGate; an unclassified tool is refused there.
        val module = ComposioModule({ true }, { emptyList() }, { emptyList() }, { "" }, { "owner" }, execution)
        module.tools.forEach { assertEquals(it.definition.name,
            org.ecangi.agent.iaaa.governance.ActionGate.Category.OWNER_CONNECTOR,
            org.ecangi.agent.iaaa.governance.ActionGate.categoryOf(it.definition.name)) }
    }
}
