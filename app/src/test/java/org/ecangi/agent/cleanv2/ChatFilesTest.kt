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
        val chat = listOf(pdf) + (1..30).map { ChatMessage(if (it % 2 == 0) "assistant" else "user",
            "m$it".padStart(3_000)) }
        val kept = ChatFiles.recent(chat)
        assertEquals(pdf, kept.first())
        assertEquals(11, kept.size)
        assertTrue(kept.size <= ChatFiles.KEPT)
        assertEquals("m30", kept.last().content.trim())
    }

    @Test fun shortMessagesGoFartherBackThanTenAndLongOnesDoNot() {
        fun chat(n: Int, size: Int) = (1..n).map { ChatMessage(if (it % 2 == 0) "assistant" else "user",
            "m$it".padEnd(size)) }
        assertEquals("m1", ChatFiles.recent(chat(30, 20)).first().content.trim())
        assertEquals("never more than forty", 40, ChatFiles.recent(chat(90, 20)).size)
        assertEquals("ten at least, whatever their length", 10, ChatFiles.recent(chat(30, 9_000)).size)
        assertEquals(20, ChatFiles.recent(chat(30, 800)).size)
    }

    @Test fun aLongEarlierMessageIsNeverCutInSilence() {
        val text = "البداية " + "x".repeat(30_000) + " والنهاية"
        val sent = ChatFiles.reminded(listOf("user" to text, "assistant" to "ok", "user" to "a", "assistant" to "b",
            "user" to text))
        val old = sent.first().second; val near = sent.last().second
        for (words in listOf(old, near)) {
            assertTrue(words.startsWith("البداية") && words.endsWith("والنهاية"))
            assertTrue("the model is told what is missing", "characters of this message are not shown" in words)
        }
        assertTrue("the last exchanges keep more", near.length > 16_000 && old.length in 4_000..4_400)
        val kept = near.substringBefore("\n[…").length + near.substringAfter("…]\n").length
        assertTrue("the number is true", near.contains("[… ${text.length - kept} characters"))
        assertEquals("a whole message is untouched", "ok", sent[1].second)
    }

    @Test fun savedFilesAndPicturesAreNamedAndPlainWordsAreUntouched() {
        val made = ChatFiles.text(ChatMessage("assistant", "تم", outputs = listOf("جدول.xlsx")))
        assertTrue(made.contains("saved_by_eagle") && made.contains("جدول.xlsx"))
        assertTrue(ChatFiles.text(pdf.copy(attachment = "photo.jpg")).contains("\"pictures\""))
        assertEquals("hello", ChatFiles.text(ChatMessage("user", "hello")))
    }
}
