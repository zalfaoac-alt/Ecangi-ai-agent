package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The rolling-summary plan of DeepMemoryLearning.kt (the learning and provider paths are in C4GovernanceTest). */
class DeepMemoryLearningTest {
    private fun messages(n: Int) = (0 until n).map { i ->
        ChatMessage(if (i % 2 == 0) "user" else "assistant", "m$i", 1000L + i) }

    @Test fun aSummaryWaitsForEnoughOlderMessagesAndCoversThemOnce() {
        val store = SessionSummaries(File(Files.createTempDirectory("summary-plan").toFile(), "summaries.json"))
        assertNull("inside the recent window: nothing to summarise",
            DeepMemory.summaryPlan(messages(4), "q", "r", store))
        val plan = DeepMemory.summaryPlan(messages(20), "question", "reply", store)!!
        assertEquals(DeepMemory.key(messages(20)), plan.key)
        assertEquals(plan.newer.size, plan.covered)
        store.put(plan.key, plan.covered, "summary")
        assertNull("nothing new since the last summary",
            DeepMemory.summaryPlan(messages(20), "question", "reply", store))
    }
}
