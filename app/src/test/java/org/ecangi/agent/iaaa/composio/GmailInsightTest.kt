package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class GmailInsightTest {
    private fun map(args: String) =
        GmailReadMapping.map(NativeToolCall("c1", GmailIntentExecution.NAME, args), emptyList())

    @Test fun historyFollowupAndAwaitingBecomeBoundedListQueries() {
        val history = JSONObject(map("""{"kind":"history","query":"ann@example.test"}""")!!.arguments)
        assertEquals("(from:ann@example.test OR to:ann@example.test)", history.getString("query"))
        assertEquals(20, history.getInt("max_results"))
        assertEquals("invoice", JSONObject(map("""{"kind":"history","query":"invoice"}""")!!.arguments)
            .getString("query"))
        assertTrue(JSONObject(map("""{"kind":"followup"}""")!!.arguments).getString("query").contains("is:unread"))
        assertTrue(JSONObject(map("""{"kind":"awaiting"}""")!!.arguments).getString("query").contains("in:sent"))
        assertEquals(GmailTools.LIST, map("""{"kind":"awaiting"}""")!!.name)
        for (bad in listOf("""{"kind":"history"}""", """{"kind":"history","query":" "}""",
            """{"kind":"followup","query":"x"}""", """{"kind":"awaiting","query":"x"}""",
            """{"kind":"history","query":"a","position":1}""")) assertNull(bad, map(bad))
    }

    @Test fun analysisCountsOnlyWhatGmailReturned() {
        val rows = listOf(
            JSONObject("""{"messageTimestamp":"2026-12-01T10:00:00Z","thread_id":"t1","unread":true}"""),
            JSONObject("""{"messageTimestamp":"2026-12-10T10:00:00Z","thread_id":"t1","unread":false}"""),
            JSONObject("""{"messageTimestamp":"2026-12-12T10:00:00Z","thread_id":"t2"}"""))
        val zone = ZoneId.of("UTC")
        val text = GmailInsight.analysis("history", rows, "Show history", zone)
        assertTrue(text, text.contains("3 messages in 2 conversations, from 2026-12-01 to 2026-12-12"))
        assertTrue(text.contains("Unread: 1."))
        assertTrue(GmailInsight.analysis("awaiting", rows, "Check", zone).contains("answered"))
        assertTrue(GmailInsight.analysis("followup", rows, "Check", zone).contains("unread"))
        assertEquals("", GmailInsight.analysis("history", emptyList(), "Check", zone))
        assertNotNull(GmailInsight.kindOf(NativeToolCall("c", GmailIntentExecution.NAME, """{"kind":"history"}""")))
        assertNull(GmailInsight.kindOf(NativeToolCall("c", GmailIntentExecution.NAME, """{"kind":"list"}""")))
        assertNull(GmailInsight.kindOf(NativeToolCall("c", "gmail_list", """{"kind":"history"}""")))
    }
}
