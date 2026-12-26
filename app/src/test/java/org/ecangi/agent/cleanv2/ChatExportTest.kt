package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatExportTest {
    @Test fun theWholeChatIsWrittenInOrderWithNamesOfItsFiles() {
        val chat = ChatSession("1", "تقرير المبيعات", listOf(
            ChatMessage("user", "لخّص الملف", 1_000L, attachment = "sales.pdf"),
            ChatMessage("assistant", "المجموع 500\uE000", 2_000L, outputs = listOf("summary.docx"))), 2_000L)
        val text = speaking("ar") { ChatExport.markdown(chat) }
        assertTrue(text, text.startsWith("# تقرير المبيعات\n\n## أنت · 1970-01-01"))
        assertTrue(text, text.indexOf("sales.pdf") < text.indexOf("## Eagle") && text.contains("- 📎 summary.docx"))
        assertFalse(text, text.contains('\uE000'))
        assertTrue(speaking("fr") { ChatExport.markdown(chat) }.contains("## Vous · "))
    }

    /** CHT-14: what goes out is counted before it leaves, secrets are out, and file names are his choice. */
    @Test fun aSharedCopyHidesSecretsAndCanLeaveFileNamesOut() {
        val chat = ChatSession("1", "شيء", listOf(
            ChatMessage("user", "password: Hunter2xyz", 1_000L, attachment = "bank.pdf"),
            ChatMessage("assistant", "تم", 2_000L)), 2_000L)
        assertEquals(ChatExport.Summary(messages = 2, hidden = 1, files = 1), ChatExport.summary(chat))
        val text = ChatExport.markdown(chat, withFileNames = false)
        assertFalse(text, text.contains("Hunter2xyz") || text.contains("bank.pdf"))
        val notice = speaking("en") { org.ecangi.agent.cleanv2.components.sharingNotice(chat) }
        assertTrue(notice, notice.contains("2 messages") && notice.contains("hidden in 1 messages") && notice.contains("names (1)"))
        val plain = chat.copy(messages = listOf(ChatMessage("user", "مرحبا", 1_000L)))
        assertEquals(1, speaking("en") { org.ecangi.agent.cleanv2.components.sharingNotice(plain) }.split("\n\n").size)
    }

    @Test fun theFileNameIsSafeOnAnyPhone() {
        assertEquals("ملخص 2026 2026-12-26.md", ChatExport.fileName("ملخص: 2026/", "2026-12-26"))
        assertEquals("Eagle 2026-12-26.md", ChatExport.fileName("???", "2026-12-26"))
    }
}
