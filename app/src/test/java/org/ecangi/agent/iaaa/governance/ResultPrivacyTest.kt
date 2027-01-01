package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.RunPolicy
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultPrivacyTest {
    private val find = JSONObject().put("steps", JSONArray().put(JSONObject().put("need", "look up PRIVATE-ORCH-777")))

    @Test fun everyKnownPrivateToolAndEveryUnknownToolIsPrivate() {
        ActionPolicy.PRIVATE_TOOLS.forEach { assertTrue(it, ResultPrivacy.mayHoldPrivate(it)) }
        listOf("project_list", "project_brief", "task_status", "list_schedules", "connect_dots", "screen_tap",
            "screen_scroll", "a_tool_added_next_year").forEach { assertTrue(it, ResultPrivacy.mayHoldPrivate(it)) }
        listOf("get_time", "web_search", "set_alarm", "tool_find").forEach {
            assertFalse(it, ResultPrivacy.mayHoldPrivate(it)) }
    }

    @Test fun aToolSearchAfterAProjectOrTaskWasReadShowsTheTextFirst() {
        listOf("project_brief", "task_status", "a_tool_added_next_year").forEach { tool ->
            listOf(true, false).forEach { ok ->
                val run = RunPolicy("find relevant tools")
                assertNull(run.gate("tool_find", false, find))
                run.observe(tool, ToolExecutionRecord("1", tool, ok, "PRIVATE-ORCH-777", transportSuccess = true))
                assertEquals("$tool $ok", RunPolicy.ASK, run.gate("tool_find", false, find))
                assertEquals("COMPOSIO_UNTRUSTED_CONTEXT", run.gate("composio_search", false))
            }
        }
    }

    /** Dot THIRD-01: what a connected server or app answers is his private material. */
    @Test fun whatAServerSaidDoesNotLeaveUnseen() {
        fun receipt(server: String) = JSONObject().put("success", true).put("untrusted_server_text",
            "syntheticconfidentialname")
            .put("server", server).toString()
        listOf("mcp_read", "mcp_act", "composio_execute").forEach { tool ->
            val run = RunPolicy("what does my server say?")
            run.observe(tool, ToolExecutionRecord("1", tool, true, receipt("s1")))
            val derived = JSONObject().put("query", "syntheticconfidentialname address")
            assertTrue(tool, run.searchNeedsApproval("web_search", derived))
            assertTrue(tool, run.searchNeedsApproval("mcp_discover", derived))
            assertTrue(tool, run.urlNeedsApproval("read_web_page",
                JSONObject().put("url", "https://a.example/?q=syntheticconfidentialname")))
            assertFalse("a general question goes on", run.searchNeedsApproval("web_search",
                JSONObject().put("query", "weather in Paris")))
            assertTrue("another server", run.searchNeedsApproval("mcp_read", JSONObject().put("server", "s2")))
        }
        val same = RunPolicy("q").apply { observe("mcp_read",
            ToolExecutionRecord("1", "mcp_read", true, receipt("s1"))) }
        assertFalse("the same server may be read on",
            same.searchNeedsApproval("mcp_read", JSONObject().put("server", "s1")))
    }
}
