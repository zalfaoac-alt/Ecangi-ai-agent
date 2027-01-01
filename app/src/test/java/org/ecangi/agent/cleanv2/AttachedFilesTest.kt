package org.ecangi.agent.cleanv2

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachedFilesTest {
    @Test fun oneFileIsSentExactlyAsBefore() = runBlocking {
        assertEquals("alone a.pdf", AttachedFiles.prompt("q", listOf("a.pdf")) { "alone $it" })
        assertEquals("alone null", AttachedFiles.prompt("q", emptyList()) { "alone $it" })
    }

    @Test fun everyFileIsReadAndAFailureIsToldBesideItsName() = runBlocking {
        val text = AttachedFiles.prompt("قارن", listOf("a.pdf", "b.docx", "long.txt")) { name ->
            when (name) {
                "b.docx" -> error("broken")
                "long.txt" -> "x".repeat(30_000)
                else -> "User question: قارن\nDocument: a.pdf\nالمجموع 5"
            }
        }
        assertTrue(text.startsWith("User question: قارن\nThe owner attached 3 files"))
        assertEquals(1, Regex("User question").findAll(text).count())
        assertTrue(text.contains("FILE 1 of 3: a.pdf\nDocument: a.pdf\nالمجموع 5"))
        assertTrue(text.contains("FILE 2 of 3: b.docx\nThis file could not be read"))
        assertTrue(text.contains("only the first part") && text.length < 26_000)
    }

    @Test fun severalPicturesAreLookedAtTogetherSoTheyCanBeCompared() = runBlocking {
        val files = listOf("a.jpg", "report.pdf", "b.png")
        val text = AttachedFiles.prompt("قارن", files, { "BOTH " + it.joinToString("+") }) { "one $it" }
        assertTrue(text, text.contains("attached 3 files") && text.contains("BOTH a.jpg+b.png"))
        assertTrue(text, text.contains("FILE 1 of 1: report.pdf\none report.pdf") && !text.contains("one a.jpg"))
        val alone = AttachedFiles.prompt("قارن", files, { error("offline") }) { "one $it" }
        files.forEach { assertTrue(alone, alone.contains("one $it")) }
    }

    @Test fun filesAreAddedOnceAndNeverTooMany() {
        assertEquals(listOf("a", "b"), AttachedFiles.add(listOf("a"), listOf("b", "a")))
        assertEquals(AttachedFiles.MAX, AttachedFiles.add(emptyList(), (1..15).map { "$it" }).size)
    }

    @Test fun theMessageKeepsAllItsFilesThroughSavingRetryAndFollowUps() {
        val plan = SendPlan.fresh(emptyList(), "", listOf("a.pdf", "b.jpg"))!!
        assertEquals(listOf("a.pdf", "b.jpg"), plan.user.attachments)
        val saved = ChatHistoryManager.deserialize(ChatHistoryManager.serialize(
            listOf(ChatSession("1", "t", plan.messages, 1L)))).single().messages.single()
        assertEquals(plan.user, saved)
        val again = SendPlan.retry(listOf(saved), SendPlan.interrupted(listOf(saved))!!)
        assertEquals(listOf("a.pdf", "b.jpg"), again.user.attachments)
        assertTrue(ChatFiles.text(saved).contains("\"attached_by_owner\":[\"a.pdf\",\"b.jpg\"]"))
        assertEquals(emptyList<String>(), ChatMessage("user", "x").attachments)
    }
}
