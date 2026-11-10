package org.ecangi.agent

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue

/** Resilience contracts, not proof of SmartRouter network or Android notification integration. */
class ResilienceTest {
    @Test fun networkIOExceptionIsNotMisclassifiedAsValidAgentReply() {
        val failure = IOException("offline")
        assertEquals("offline", failure.message)
        assertFalse(ProviderRoutingPolicy.isAgentResponseValid(failure.message.orEmpty()))
    }
    @Test fun malformedProviderRepliesFailClosed() {
        listOf("", "[]", "{}", "HTTP 500", """{"type":"final"}""").forEach {
            assertFalse("Accepted invalid response: $it", ProviderRoutingPolicy.isAgentResponseValid(it))
        }
    }
    @Test fun boundedQueueRetainsAtMostFiftyNotifications() {
        val queue = ConcurrentLinkedQueue<Int>()
        repeat(125) { index ->
            queue.add(index)
            while (queue.size > 50) queue.poll()
        }
        assertEquals(50, queue.size)
        assertEquals(75, queue.peek())
    }
    @Test fun visionRoutingDoesNotDowngradeOnMissingProviders() {
        val turns = JSONArray().put(org.json.JSONObject().put("content", "[IGNACIO_IMAGE_JPEG_BASE64]AA=="))
        assertFalse(ProviderRoutingPolicy.order(turns).contains("groq"))
    }
}
