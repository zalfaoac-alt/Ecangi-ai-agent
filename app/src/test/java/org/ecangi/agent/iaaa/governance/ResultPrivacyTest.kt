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
}
