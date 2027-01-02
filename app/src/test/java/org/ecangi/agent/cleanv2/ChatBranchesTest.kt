package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.ChatBranches.Thread
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** CHT-11 and CHT-13: an edited message starts the chat again from there, and the earlier version is never lost. */
class ChatBranchesTest {
    private fun user(text: String, at: Long) = ChatMessage("user", text, at)
    private fun eagle(text: String, at: Long) = ChatMessage("assistant", text, at)
    private fun words(thread: Thread) = thread.messages.joinToString(" ") { it.content }
    private val chat = Thread(listOf(user("q1", 1), eagle("a1", 2), user("q2", 3), eagle("a2", 4)), emptyList())

    @Test fun anEditReplacesTheMessageAndWhatFollowedAndHeCanGoBackAndForth() {
        val index = ChatBranches.indexOf(chat.messages, 3L)!!
        val sent = ChatBranches.edited(chat, index, user("q2-new", 5))
        val now = sent.copy(messages = sent.messages + eagle("a2-new", 6))
        assertEquals("q1 a1 q2-new a2-new", words(now))
        assertEquals(AnswerVersions.Place(2, 2, 2), ChatBranches.place(now, now.messages[2]))
        val back = ChatBranches.show(now, 2, 1)
        assertEquals("q1 a1 q2 a2", words(back))
        assertEquals(AnswerVersions.Place(2, 1, 2), ChatBranches.place(back, back.messages[2]))
        assertEquals("q1 a1 q2-new a2-new", words(ChatBranches.show(back, 2, 2)))
        assertNull("a message never edited has no versions", ChatBranches.place(now, now.messages[0]))
        assertNull("answers have their own versions", ChatBranches.place(now, now.messages[3]))
    }

    @Test fun theFirstMessageCanBeEditedAndVersionsInsideAVersionSurvive() {
        val second = ChatBranches.edited(chat, 2, user("q2b", 5))
        val first = ChatBranches.edited(second, 0, user("q1b", 7))
        assertEquals("q1b", words(first))
        assertEquals(AnswerVersions.Place(0, 2, 2), ChatBranches.place(first, first.messages[0]))
        val back = ChatBranches.show(first, 0, 1)
        assertEquals("q1 a1 q2b", words(back))
        assertEquals("the edit inside it is still there", 2, ChatBranches.place(back, back.messages[2])!!.count)
        assertEquals("q1 a1 q2 a2", words(ChatBranches.show(back, 2, 1)))
    }

    @Test fun anUnknownVersionOrPlaceChangesNothing() {
        val now = ChatBranches.edited(chat, 2, user("q2b", 5))
        assertSame(now, ChatBranches.show(now, 2, 9))
        assertSame(now, ChatBranches.show(now, 2, 2))
        assertSame(now, ChatBranches.show(now, 99, 1))
        assertNull(ChatBranches.indexOf(chat.messages, null))
        assertNull("an answer is not his to edit", ChatBranches.indexOf(chat.messages, 2L))
    }

    @Test fun versionsAreSavedMaskedInTheBackupAndRejoinedWithoutMixing() {
        val now = ChatBranches.edited(chat, 2, user("q2b", 5))
        val mine = ChatSession("c", "t", now.messages, 5, branches = now.branches)
        assertEquals(mine, ChatHistoryManager.deserialize(ChatHistoryManager.serialize(listOf(mine))).single())
        assertEquals(5, mine.everyMessage.size)
        val secret = mine.copy(branches = listOf(ChatBranch(2, listOf(user("password: Hunter2xyz", 3)))))
        assertFalse(ChatHistoryManager.serialize(MemoryBackup.masked(listOf(secret))).contains("Hunter2xyz"))

        // A backup made before the edit: its messages are already kept aside, so the open version stays as it is.
        val before = ChatSession("c", "t", chat.messages, 4)
        val joined = MemoryBackup.mergeSessions(listOf(mine), listOf(before)).single()
        assertEquals(mine.messages, joined.messages)
        assertEquals(mine.branches, joined.branches)
        // A backup that holds another version brings it back as a version.
        val other = mine.copy(branches = now.branches + ChatBranch(2, listOf(user("q2c", 8))))
        val both = MemoryBackup.mergeSessions(listOf(mine), listOf(other)).single()
        assertEquals(2, both.branches.size)
        assertEquals(both, MemoryBackup.mergeSessions(listOf(both), listOf(other)).single())
        // The other phone shows the version that is aside here: nothing is lost and nothing is doubled.
        val turned = ChatBranches.show(now, 2, 1)
        val across = MemoryBackup.mergeSessions(listOf(mine),
            listOf(mine.copy(messages = turned.messages, branches = turned.branches))).single()
        assertEquals(mine.messages, across.messages)
        assertTrue(across.branches.single().messages.map { it.content } == listOf("q2", "a2"))
    }

    /** Dot S2-01: two phones share his question, but the answers differ. */
    @Test fun aVersionWithTheSameQuestionAndAnotherAnswerIsKept() {
        val screen = listOf(user("q", 1), eagle("mine", 2))
        val other = ChatBranch(0, listOf(user("q", 1), eagle("theirs", 3)))
        assertEquals(listOf(other), ChatBranches.join(screen, emptyList(), listOf(other)))
        val whole = ChatBranch(0, screen)
        assertEquals("the same version is not kept twice", emptyList<ChatBranch>(),
            ChatBranches.join(screen, emptyList(), listOf(whole)))
        val thread = Thread(screen, listOf(other))
        assertEquals(AnswerVersions.Place(0, 2, 2), ChatBranches.place(thread, screen[0]))
        val shown = ChatBranches.show(thread, 0, 1)
        assertEquals("q theirs", words(shown))
        assertEquals("q mine", words(ChatBranches.show(shown, 0, 1)))
    }

    @Test fun equalWordsAndTimestampDoNotEraseADifferentOutputVersion() {
        val displayed = listOf(user("q", 1), eagle("saved", 2).copy(outputs = listOf("created/a.pdf")))
        val incoming = ChatBranch(0, listOf(user("q", 1), eagle("saved", 2).copy(outputs = listOf("created/b.pdf"))))
        val retained = ChatBranches.join(displayed, emptyList(), listOf(incoming))
        assertEquals(listOf(incoming), retained)
        assertEquals(retained, ChatBranches.join(displayed, retained, listOf(incoming)))
    }

    @Test fun allPermutationsOfTheSameBranchMessagesOnlyDeduplicateTheSameOrderedPath() {
        val a = user("first", 1)
        val b = eagle("second", 2)
        val c = user("third", 3)
        val screen = listOf(a, b, c)
        val paths = listOf(listOf(a,b,c),listOf(a,c,b),listOf(b,a,c),listOf(b,c,a),listOf(c,a,b),listOf(c,b,a))
        val branches = paths.map { ChatBranch(0, it) }
        assertEquals(branches.drop(1), ChatBranches.join(screen, emptyList(), branches))
        assertEquals(emptyList<ChatBranch>(), ChatBranches.join(screen, emptyList(), listOf(ChatBranch(2, listOf(c)))))
        assertEquals(listOf(ChatBranch(1, listOf(c))), ChatBranches.join(screen, emptyList(),
            listOf(ChatBranch(1, listOf(c)))))
    }

}
