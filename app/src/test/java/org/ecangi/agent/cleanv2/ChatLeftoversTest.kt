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
