package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SessionSummariesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun summaryIsUpdatedEveryFewMessages() {
        val s = SessionSummaries(File(tmp.root, "s.json"))
        assertFalse(s.needsUpdate("k", 3))
        assertTrue(s.needsUpdate("k", 4))
        s.put("k", 4, "ملخص")
        assertFalse(s.needsUpdate("k", 6))
        assertTrue(s.needsUpdate("k", 8))
        assertEquals("ملخص", SessionSummaries(File(tmp.root, "s.json")).get("k")!!.text)
    }

    @Test fun mergeKeepsTheLongerSummary() {
        val s = SessionSummaries(File(tmp.root, "m.json"))
        s.put("a", 8, "طويل"); s.put("b", 4, "قصير")
        val incoming = JSONObject().put("a", JSONObject().put("covered", 4).put("text", "x"))
            .put("b", JSONObject().put("covered", 12).put("text", "أحدث")).put("c",
                JSONObject().put("covered", 4).put("text", "جديد"))
        assertEquals(2, s.mergeFrom(incoming))
        assertEquals("طويل", s.get("a")!!.text); assertEquals("أحدث", s.get("b")!!.text);
            assertEquals("جديد", s.get("c")!!.text)
    }

    @Test fun promptKeepsTheEarlierSummary() {
        val m = SessionSummaries.messages("سابق", listOf("user" to "سؤال", "assistant" to "جواب")).toString()
        assertTrue(m.contains("سابق")); assertTrue(m.contains("Owner: سؤال"))
    }
}
