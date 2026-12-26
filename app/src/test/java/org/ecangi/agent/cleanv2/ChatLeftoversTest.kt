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
        assertEquals(0, ChatLeftovers({ "damaged" }, { true }).waiting())
    }
}
