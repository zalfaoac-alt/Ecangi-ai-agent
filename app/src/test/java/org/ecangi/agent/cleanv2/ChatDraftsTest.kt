package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatDraftsTest {
    private var disk: String? = null
    private fun open() = ChatDrafts({ disk }, { disk = it })

    @Test fun unsentWordsStayWithTheirChatAfterClosingEagle() {
        open().apply { keep("a", "رسالة لم أرسلها"); keep("b", "other") }
        val again = open()
        assertEquals("رسالة لم أرسلها", again.of("a"))
        assertEquals("other", again.of("b"))
        assertEquals("", again.of("c"))
    }

    @Test fun wordsHeDoesNotWantStoredNeverReachTheDisk() {
        val drafts = ChatDrafts({ disk }, { disk = it }, { box -> box.substringBefore(" spoken") })
        drafts.keep("a", "typed spoken secret")
        assertEquals("typed", open().of("a"))
        assertFalse(disk.orEmpty().contains("secret"))
    }

    @Test fun aSentOrErasedDraftLeavesNothingBehind() {
        val drafts = open()
        drafts.keep("a", "secret plan")
        drafts.keep("a", "")
        assertEquals("", open().of("a"))
        assertFalse(disk.orEmpty().contains("secret plan"))
    }

    @Test fun onlyTheLatestChatsAreKeptAndDamageNeverBreaksTyping() {
        val drafts = open()
        (0..ChatDrafts.MAX_CHATS).forEach { drafts.keep("c$it", "w$it") }
        assertEquals("", drafts.of("c0"))
        assertEquals("w1", drafts.of("c1"))
        disk = "not json"
        assertEquals("", open().of("c1"))
        val sealed = ChatDrafts({ error("no key") }, { error("no key") })
        sealed.keep("a", "x")
        assertTrue(sealed.of("a") == "x")
    }

    /** CHT-19: a long draft comes back whole, and a write that failed is said and tried again. */
    @Test fun aLongDraftIsWholeAndAFailedWriteIsKnown() {
        val long = "كلمة ".repeat(20_000)
        assertTrue(open().keep("a", long))
        assertEquals(long, open().of("a"))
        var full = true
        val drafts = ChatDrafts({ disk }, { check(!full) { "disk full" }; disk = it })
        assertFalse(drafts.keep("b", "words"))
        assertEquals("still in the box", "words", drafts.of("b"))
        full = false
        assertTrue("the same words are tried again", drafts.keep("b", "words"))
        assertEquals("words", open().of("b"))
    }

    @Test fun interruptedDraftWritesNeverEraseTheOtherAcknowledgedChat() {
        for (afterWrite in listOf(false, true)) {
            disk = null
            open().apply { keep("a", "acknowledged A"); keep("b", "acknowledged B") }
            val crash = ChatDrafts({ disk }, { change ->
                if (afterWrite) disk = change
                error("interrupted fixture")
            })
            assertFalse(crash.keep("a", "new A"))
            val reopened = open()
            assertEquals("acknowledged B", reopened.of("b"))
            assertEquals(if (afterWrite) "new A" else "acknowledged A", reopened.of("a"))
        }
    }

    @Test fun twoOpenScreensCannotEraseEachOthersAcknowledgedDrafts() {
        val first = open()
        val second = open()
        first.of("a")
        second.of("b")
        assertTrue(first.keep("a", "from first screen"))
        assertTrue(second.keep("b", "from second screen"))
        val reopened = open()
        assertEquals("from first screen", reopened.of("a"))
        assertEquals("from second screen", reopened.of("b"))
    }

    @Test fun retryingOneChatsFailedSaveCannotOverwriteANewerAcknowledgedEditToAnotherChat() {
        open().keep("a", "original")
        var writable = false
        val first = ChatDrafts({ disk }, { check(writable) { "temporary disk refusal" }; disk = it })
        assertFalse(first.keep("a", "older unsaved edit"))
        assertTrue(open().keep("a", "newer acknowledged edit"))
        writable = true
        assertFalse(first.keep("b", "another draft"))
        val saved = open()
        assertEquals("newer acknowledged edit", saved.of("a"))
        assertEquals("another draft", saved.of("b"))
        assertEquals("older unsaved edit", first.of("a"))
    }

    @Test fun recoveringTheKeyNeverOverwritesDraftsThatCouldNotBeReadAtStartup() {
        open().apply { keep("old-a", "first draft"); keep("old-b", "second draft") }
        val original = disk
        var ready = false
        val drafts = ChatDrafts({ check(ready) { "temporary key refusal" }; disk },
            { check(ready) { "temporary key refusal" }; disk = it })
        assertEquals("", drafts.of("old-a"))
        assertFalse(drafts.keep("new-c", "new draft"))
        assertEquals(original, disk)
        ready = true
        assertTrue(drafts.keep("new-c", "new draft"))
        val recovered = open()
        assertEquals("first draft", recovered.of("old-a"))
        assertEquals("second draft", recovered.of("old-b"))
        assertEquals("new draft", recovered.of("new-c"))
    }

    /** "Delete all chats" left what he had typed and not sent on the phone. */
    @Test fun clearingLeavesNoUnsentWordInAnyChat() {
        val screen = open().apply { keep("a", "secret plan"); keep("never-sent", "other") }
        assertTrue(open().clear())
        assertFalse(disk.orEmpty().contains("secret"))
        assertEquals("", screen.of("a"))
        assertFalse(ChatDrafts({ disk }, { error("full") }).clear())
    }
}
