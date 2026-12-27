package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareChatTest {
    @Test fun heIsToldWhatLeavesThePhoneBeforeItLeaves() {
        val chat = ChatSession("1", "شيء", listOf(
            ChatMessage("user", "password: Hunter2xyz", 1_000L, attachment = "bank.pdf"),
            ChatMessage("assistant", "تم", 2_000L)), 2_000L)
        val notice = speaking("en") { sharingNotice(chat) }
        assertTrue(notice, notice.contains("2 messages") && notice.contains("hidden in 1 messages") &&
            notice.contains("names (1)"))
        val plain = chat.copy(messages = listOf(ChatMessage("user", "مرحبا", 1_000L)))
        assertEquals(1, speaking("en") { sharingNotice(plain) }.split("\n\n").size)
    }
}
