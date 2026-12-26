package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatFindTest {
    private val chat = listOf(ChatMessage("user", "أين الفاتورة؟"),
        ChatMessage("assistant", "في المجلد", outputs = listOf("invoice 12.pdf")),
        ChatMessage("user", "شكراً", attachment = "INVOICE-9.pdf"), ChatMessage("assistant", "فاتورةٌ أخرى"))

    @Test fun aWordIsFoundInMessagesAndInTheNamesOfTheirFiles() {
        assertEquals(listOf(0, 3), ChatFind.places(chat, "فاتورة"))
        assertEquals(listOf(1, 2), ChatFind.places(chat, "Invoice"))
        assertEquals(emptyList<Int>(), ChatFind.places(chat, "  "))
        assertEquals(emptyList<Int>(), ChatFind.places(chat, "zebra"))
    }

    @Test fun upAndDownGoRound() {
        assertEquals(0, ChatFind.step(2, 1, 3))
        assertEquals(2, ChatFind.step(0, -1, 3))
        assertEquals(0, ChatFind.step(0, 1, 0))
    }
}
