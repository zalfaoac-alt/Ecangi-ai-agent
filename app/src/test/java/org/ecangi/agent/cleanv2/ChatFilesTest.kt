package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner's phone, 26 Dec 2026: one message after attaching a PDF, Eagle said no file had arrived. */
class ChatFilesTest {
    private val pdf = ChatMessage("user", "لخّص هذا الملف", attachment = "Eagle_Arabic_Test.pdf")

    @Test fun theNextRequestStillKnowsTheAttachedFile() {
        val plan = SendPlan.fresh(listOf(pdf, ChatMessage("assistant", "خمس نقاط")), "حوّل الجدول إلى Excel", null)!!
        val sent = ChatTurn.historyContext(plan.previous, emptyMap())
        assertTrue(sent.first().second, sent.first().second.contains("\"Eagle_Arabic_Test.pdf\""))
        assertTrue(sent.first().second.endsWith("لخّص هذا الملف"))
        assertFalse(sent.last().second.contains("Eagle_Arabic_Test.pdf"))
    }

    @Test fun aLongMessageIsCutAfterTheFileNameNotBeforeIt() {
        val long = pdf.copy(content = "a".repeat(9000))
        assertTrue(ChatFiles.text(long).take(4000).contains("Eagle_Arabic_Test.pdf"))
    }

    @Test fun aFileFromMuchEarlierIsNotForgotten() {
        val chat = listOf(pdf) + (1..30).map { ChatMessage(if (it % 2 == 0) "assistant" else "user", "m$it") }
        val kept = ChatFiles.recent(chat)
        assertEquals(pdf, kept.first())
        assertEquals(11, kept.size)
        assertTrue(kept.size <= ChatFiles.KEPT)
        assertEquals("m30", kept.last().content)
    }

    @Test fun savedFilesAndPicturesAreNamedAndPlainWordsAreUntouched() {
        val made = ChatFiles.text(ChatMessage("assistant", "تم", outputs = listOf("جدول.xlsx")))
        assertTrue(made.contains("saved_by_eagle") && made.contains("جدول.xlsx"))
        assertTrue(ChatFiles.text(pdf.copy(attachment = "photo.jpg")).contains("\"pictures\""))
        assertEquals("hello", ChatFiles.text(ChatMessage("user", "hello")))
    }
}
