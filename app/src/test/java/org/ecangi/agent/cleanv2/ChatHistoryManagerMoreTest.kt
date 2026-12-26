package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHistoryManagerMoreTest {
    private fun session(id: String, at: Long, trashed: Boolean = false, revision: Long = 0) =
        ChatSession(id, "T$id", listOf(ChatMessage("user", "hi $id", at)), at, trashed, revision)

    /** CHT-03: 40 characters instead of 30, and never the middle of a word when there is a space to cut at. */
    @Test fun longTitlesAreCutBetweenWords() {
        assertEquals("x".repeat(40) + "…", ChatHistoryManager.titleFor(listOf(ChatMessage("user", "x".repeat(45)))))
        assertEquals("x".repeat(40), ChatHistoryManager.titleFor(listOf(ChatMessage("user", "x".repeat(40)))))
        assertEquals("ما هي أفضل الجامعات لدراسة الهندسة…", ChatHistoryManager.titleFor(
            listOf(ChatMessage("user", "ما هي أفضل الجامعات لدراسة الهندسة المعمارية في أوروبا؟"))))
    }

    @Test fun aTitleIsTheFirstLineWithoutMarksAndAFileSentAloneGivesItsName() {
        assertEquals("خطة السفر", ChatHistoryManager.titleFor(listOf(ChatMessage("user", "\n## خطة   السفر\n- تذاكر"))))
        assertEquals("-5 degrees tomorrow?", ChatHistoryManager.titleFor(listOf(ChatMessage("user", "-5 degrees tomorrow?"))))
        val alone = ChatMessage("user", SendPlan.defaultPrompt("عقد الإيجار.pdf", "fr"), attachment = "عقد الإيجار.pdf")
        assertEquals("عقد الإيجار", ChatHistoryManager.titleFor(listOf(alone)))
        assertEquals("هل هذا العقد عادل؟", ChatHistoryManager.titleFor(listOf(alone.copy(content = "هل هذا العقد عادل؟"))))
    }

    @Test fun aBlankFirstMessageGivesTheDefaultTitleAndSpacesAreTrimmed() {
        assertEquals("محادثة جديدة", speaking("ar") { ChatHistoryManager.titleFor(listOf(ChatMessage("user", "   "))) })
        assertEquals("New chat", speaking("en") {
            ChatHistoryManager.titleFor(listOf(ChatMessage("assistant", "only a reply"))) })
        assertEquals("hello", ChatHistoryManager.titleFor(listOf(ChatMessage("user", "  hello \n"))))
    }

    @Test fun startupSkipsTrashedChatsAndTheNewestComesFirst() {
        val list = listOf(session("a", 9, trashed = true), session("b", 5), session("c", 3))
        assertEquals("b", ChatHistoryManager.startupSession(list)?.id)
        assertNull(ChatHistoryManager.startupSession(listOf(session("a", 9, trashed = true))))
        assertNull(ChatHistoryManager.startupSession(emptyList()))
    }

    @Test fun upsertAddsANewSessionAndSortsNewestFirst() {
        val result = ChatHistoryManager.upsert(listOf(session("a", 5), session("b", 2)), session("c", 9))
        assertEquals(listOf("c", "a", "b"), result.map { it.id })
        val replaced = ChatHistoryManager.upsert(result, session("b", 20))
        assertEquals(listOf("b", "c", "a"), replaced.map { it.id })
    }

    @Test fun everyOptionalMessageFieldSurvivesAFullRoundTrip() {
        val full = ChatMessage("assistant", "Done", 11L, "{\"v\":1}", "raw [1]", "label", "photo.png",
            listOf("a.pdf", "b.docx"), true, "deep")
        val restored = ChatHistoryManager.deserialize(
            ChatHistoryManager.serialize(listOf(ChatSession("s", "t", listOf(full), 1L, true, 4L)))
        ).single()
        assertEquals(full, restored.messages.single())
        assertTrue(restored.trashed)
        assertEquals(4L, restored.trashRevision)
    }

    @Test fun deserializeDropsUnknownRolesAndIgnoresUnknownLevels() {
        val raw = "[{\"id\":\"x\",\"title\":\"t\",\"updatedAt\":4,\"trashRevision\":-3,\"messages\":[" +
            "{\"role\":\"system\",\"content\":\"hidden\",\"timestamp\":1}," +
            "{\"role\":\"assistant\",\"content\":\"shown\",\"timestamp\":2,\"achievedLevel\":\"turbo\"}]}]"
        val loaded = ChatHistoryManager.deserialize(raw).single()
        assertEquals(listOf("shown"), loaded.messages.map { it.content })
        assertNull(loaded.messages.single().achievedLevel)
        assertEquals(0L, loaded.trashRevision)
        assertFalse(loaded.trashed)
        assertTrue(loaded.messages.single().outputs.isEmpty())
    }

    @Test fun mergeKeepsTheNewerDiskCopyAndAppendsSessionsSavedElsewhere() {
        val mine = listOf(session("a", 5), session("b", 5))
        val disk = listOf(session("a", 9, trashed = true, revision = 2), session("b", 1, trashed = true, revision = 6),
            session("z", 3))
        val merged = ChatHistoryManager.merge(mine, disk)
        assertEquals(listOf("a", "b", "z"), merged.map { it.id })
        assertSame(disk[0], merged[0])
        assertEquals(5L, merged[1].updatedAt)
        assertTrue(merged[1].trashed)
        assertEquals(6L, merged[1].trashRevision)
        assertEquals(disk[2], merged[2])
    }

    @Test fun aTrashDecisionWritesTheNewRevisionAndReturnsWhatWasReadBack() {
        var stored = listOf(session("a", 5), session("b", 4))
        val result = ChatHistoryManager.commitTrashDecision(stored[0], true, { stored }) { stored = it; true }
        assertTrue(result!!.trashed)
        assertEquals(1L, result.trashRevision)
        assertFalse(stored[1].trashed)
        val again = ChatHistoryManager.commitTrashDecision(result, true, { stored }) { error("no write needed") }
        assertEquals(result, again)
    }

    @Test fun staleOrUnknownTrashDecisionsAreRefused() {
        val current = session("a", 5, trashed = true, revision = 3)
        val staleFlag = current.copy(trashed = false)
        val staleRevision = current.copy(trashRevision = 2)
        assertNull(ChatHistoryManager.commitTrashDecision(staleFlag, false, { listOf(current) }) { error("no") })
        assertNull(ChatHistoryManager.commitTrashDecision(staleRevision, false, { listOf(current) }) { error("no") })
        assertNull(ChatHistoryManager.commitTrashDecision(session("q", 1), true, { listOf(current) }) { error("no") })
    }

    @Test fun aRevisionCounterAtItsLimitCannotAdvance() {
        val maxed = session("a", 5, trashed = false, revision = Long.MAX_VALUE)
        assertNull(ChatHistoryManager.commitTrashDecision(maxed, true, { listOf(maxed) }) { error("no write") })
    }
}
