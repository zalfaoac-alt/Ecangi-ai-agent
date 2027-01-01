package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit coverage of the startup recovery state; the UI path is exercised by SilentTurnAcceptanceTest. */
class CleanChatScreenTest {
    @Test fun restoredUnansweredHistoryOffersOnlyAnExplicitRetry() {
        val user = ChatMessage("user", "Please hold this request", 1)
        val restored = ChatHistoryManager.deserialize(ChatHistoryManager.serialize(
            listOf(ChatSession("chat", "test", listOf(user), 1))))
        val startup = ChatHistoryManager.startupSession(restored)!!
        val retry = SendPlan.interrupted(startup.messages)!!
        assertEquals(user, retry.message)
        assertTrue(retry.interrupted)
        assertEquals(listOf(user), SendPlan.retry(startup.messages, retry).messages)
        assertNull(SendPlan.interrupted(startup.messages + ChatMessage("assistant", "Answer", 2)))
    }
}
