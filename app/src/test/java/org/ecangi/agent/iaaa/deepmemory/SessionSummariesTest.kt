package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test fun aReopenedStoreAndAnOlderWriterCannotLoseEachOthersSummaries() {
        val file = File(tmp.root, "parallel.json")
        val prepared = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val started = java.util.concurrent.CountDownLatch(1)
        val unit = java.util.concurrent.TimeUnit.SECONDS
        val first = SessionSummaries(file) { prepared.countDown(); check(release.await(8, unit)) }
        val second = SessionSummaries(file)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val older = pool.submit { first.put("old", 4, "older screen") }
            assertTrue(prepared.await(5, unit))
            val newer = pool.submit { started.countDown(); second.put("new", 4, "newer screen") }
            assertTrue(started.await(5, unit))
            try { newer.get(1, unit) } catch (_: java.util.concurrent.TimeoutException) { /* shared lock may wait */ }
            release.countDown()
            older.get(5, unit); newer.get(5, unit)
            val reopened = SessionSummaries(file)
            assertEquals("older screen", reopened.get("old")?.text)
            assertEquals("newer screen", reopened.get("new")?.text)
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun promptKeepsTheEarlierSummary() {
        val m = SessionSummaries.messages("سابق", listOf("user" to "سؤال", "assistant" to "جواب")).toString()
        assertTrue(m.contains("سابق")); assertTrue(m.contains("Owner: سؤال"))
    }
}
