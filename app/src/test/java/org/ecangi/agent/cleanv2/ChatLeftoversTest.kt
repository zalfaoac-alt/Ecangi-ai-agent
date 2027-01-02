package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ChatLeftoversTest {
    private val chat = ChatSession("a", "secret title", listOf(ChatMessage("user", "secret words", 7L)), 7L)

    @Test fun theSameChatIsWrittenDownOnceWithoutItsWords() {
        var disk: String? = null
        val rests = ChatLeftovers({ disk }, { disk = it; true })
        rests.expect(listOf(chat)); rests.expect(listOf(chat))
        assertEquals(listOf(ChatLeftovers.Rest("a", setOf("7"))), rests.all())
        assertFalse(disk!!.contains("secret"))
    }

    /** A research started in the chat holds its question and its report, so it goes with the chat. */
    @Test fun theResearchesOfAChatAreKnownUntilTheyAreGone() {
        var disk: String? = null
        val rests = ChatLeftovers({ disk }, { disk = it; true })
        val asked = chat.copy(messages = chat.messages + ChatMessage("assistant", "started", 8L, research = "task-1"))
        assertEquals(true, rests.expect(listOf(asked)))
        assertEquals(setOf("task-1"), rests.all().single().tasks)
        rests.settle(emptySet()) { false }
        assertEquals("a failure is tried again", setOf("task-1"), rests.all().single().tasks)
        disk = "[{\"chat\":\"old\",\"times\":[\"1\"]}]"
        assertEquals("a list written by an earlier version", ChatLeftovers.Rest("old", setOf("1")), rests.all()
            .single())
    }

    @Test fun aPhoneThatCannotWriteSaysSo() {
        assertFalse(ChatLeftovers({ null }, { false }).expect(listOf(chat)))
        assertFalse(ChatLeftovers({ null }, { error("full") }).expect(listOf(chat)))
    }

    /** Dot, 63accf68: a list that cannot be read is no empty list. It is shown, kept, and replaced only after
     * everything without a chat went. */
    @Test fun aDamagedListIsShownAndClearedOnlyAfterTheSweep() {
        var disk = "damaged"; var kept = ""
        val rests = ChatLeftovers({ disk }, { disk = it; true })
        assertEquals(1, rests.waiting())
        assertFalse(rests.expect(listOf(chat)))
        rests.settle(emptySet()) { error("nothing to try") }
        rests.startAgain({ kept = it; true }) { false }
        assertEquals("a sweep that failed changes nothing", "damaged", disk)
        rests.startAgain({ kept = it; true }) { true }
        assertEquals("damaged" to 0, kept to rests.waiting())
        assertEquals(true, rests.expect(listOf(chat)))
    }
}
