package org.ecangi.agent.iaaa.actions

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.actions.ActionEntry.End
import org.ecangi.agent.iaaa.actions.ActionEntry.Source
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionEntryTest {
    private fun entry(tool: String, ok: Boolean, output: String, args: String = "{}",
                      trail: ActionTrail = ActionTrail(attended = true)) =
        ActionEntry.of(ToolExecutionRecord("1", tool, ok, output), JSONObject(args), null, trail,
            ActionEntry.Companion.Time(10, 2_000))

    @Test fun `actions and looks at private data are kept, public reading is not`() {
        listOf("set_alarm", "photos_trash", "composio_execute", "mcp_act", "read_calendar", "gmail_open", "mcp_read",
            "forget")
            .forEach { assertTrue(it, ActionEntry.kept(it, ToolPermission.APPROVAL_REQUIRED)) }
        listOf("web_search", "arithmetic", "get_time", "youtube_video")
            .forEach { assertFalse(it, ActionEntry.kept(it, ToolPermission.READ_ONLY)) }
    }

    @Test fun `each ending is told apart`() {
        fun error(code: String) = """{"success":false,"error":{"code":"$code"}}"""
        assertEquals(End.REFUSED_BY_HIM, entry("dial", false, "DENIED_BY_OWNER").end)
        assertEquals(End.REFUSED_BY_HIM, entry("composio_execute", false, error("DENIED_OR_TIMED_OUT")).end)
        assertEquals(End.NOT_ALLOWED, entry("dial", false, error("PERMISSION_DENIED")).end)
        assertEquals(End.STOPPED, entry("dial", false, "STOPPED").end)
        assertEquals(End.UNKNOWN, entry("composio_execute", false,
            """{"success":false,"result_type":"OUTCOME_UNKNOWN","error":{"code":"NETWORK"}}""").end)
        assertEquals(End.FAILED, entry("read_calendar", false, error("PROVIDER")).end)
        assertEquals(End.UNKNOWN, entry("mcp_act", false, """{"native_status":"OUTCOME_UNKNOWN"}""").end)
    }

    @Test fun `where it went and which account are kept, the content never is`() {
        val trail = ActionTrail(attended = true).apply { approved("my work mail") }
        val e = entry("composio_execute", true, """{"success":true,"toolkit":"slack","read_only":true,"data":{"text":"secret"}}""",
            """{"tool_slug":"X","arguments":{"body":"private words"}}""", trail)
        assertEquals("slack", e.target)
        assertEquals("my work mail", e.account)
        assertTrue(e.reads)
        assertEquals(Source.HIS_APPROVAL, e.source)
        assertFalse(e.toString().contains("secret") || e.toString().contains("private words"))
    }

    @Test fun `free words in a failure do not enter the record`() {
        assertEquals("OTHER", entry("dial", false, "Your password is hunter2").code)
        assertEquals("INVALID_ARGUMENT", entry("dial", false, "INVALID_ARGUMENT: \"x\" is required").code)
    }
}
