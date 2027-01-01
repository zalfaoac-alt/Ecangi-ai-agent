package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.MemorySearch.Item
import org.ecangi.agent.iaaa.deepmemory.MemorySearch.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Memory unification step 4: one search over every kind of memory. Synthetic records only. */
class MemorySearchTest {
    private fun chats(n: Int) = (1..n).map { Item(Kind.CONVERSATION,
        "[2026-0${1 + it % 9}-01] Owner: my car needs a service $it | Eagle: ok", "chat:$it") }

    @Test fun aSingleNoteIsNotHiddenByYearsOfChatsAboutTheSameThing() {
        val items = chats(500) + Item(Kind.NOTE, "car: the car insurance renews on 3 March", "note:1")
        val hits = MemorySearch.search("when does my car insurance renew", items, limit = 5)
        assertTrue(hits.any { it.kind == Kind.NOTE && it.ref == "note:1" })
        assertEquals("the best of each kind comes first", setOf(Kind.NOTE, Kind.CONVERSATION),
            hits.take(2).map { it.kind }.toSet())
    }

    @Test fun everyKindThatMatchesIsRepresentedBeforeAnySecondBest() {
        val items = listOf(
            Item(Kind.NOTE, "dentist: Dr. Haddad, Hamra", "n"), Item(Kind.NOTE, "dentist bill paid", "n2"),
            Item(Kind.FACT, "the owner's dentist is in Hamra", "f"),
            Item(Kind.PROJECT, "Project clinic move: find a dentist closer to home", "p"),
            Item(Kind.TOPIC, "TOPIC dentist: still open: the bill", "topic:1"),
            Item(Kind.SUMMARY, "We discussed the dentist appointment and the bill", "s"),
            Item(Kind.CONVERSATION, "[2026-11-02] Owner: book the dentist | Eagle: done", "c"),
            Item(Kind.SOURCE, "https://clinic.example/dentist (read 2026-11-02)", "src"))
        val hits = MemorySearch.search("dentist", items, limit = 10)
        assertEquals(Kind.entries.toSet(), hits.take(7).map { it.kind }.toSet())
        assertTrue(hits.take(7).all { it.rank == 1 })
        assertEquals(Kind.NOTE, hits.last().kind); assertEquals(2, hits.last().rank); assertEquals(8, hits.size)
    }

    @Test fun unrelatedMemoryIsNeverReturned() {
        val items = listOf(Item(Kind.NOTE, "wifi: router in the hall", "n"),
            Item(Kind.FACT, "likes Arabic coffee", "f"))
        assertEquals(emptyList<MemorySearch.Hit>(), MemorySearch.search("passport renewal date", items))
    }

    @Test fun wordFormsAcrossArabicAreFound() {
        val items = listOf(Item(Kind.NOTE, "السيارة: موعد الميكانيكي يوم الخميس", "n"),
            Item(Kind.FACT, "يحب القهوة", "f"))
        val hits = MemorySearch.search("وين سيارتي؟ شو موعد الميكانيكي", items)
        assertEquals(listOf("n"), hits.map { it.ref })
    }

    @Test fun notesEnteringTheAutomaticContextPassTheSameGatesAsFacts() {
        val notes = listOf("bank: password is Zx9pq-77", "bank: card 4111 1111 1111 1111",
            "bank: branch in Hamra opens at 8",
            "loan: the car loan payment is due on the 5th")
        assertEquals("secrets never enter", listOf("bank: branch in Hamra opens at 8"),
            DeepMemory.contextNotes("when does the bank branch open", notes))
        assertTrue(Sensitivity.isSensitive(notes[3]))
        assertEquals("a sensitive note only when asked about", listOf(notes[3]),
            DeepMemory.contextNotes("when is my loan payment due", notes))
        assertEquals(emptyList<String>(), DeepMemory.contextNotes("what's the weather", notes))
    }

    @Test fun aConversationInTheTrashLeavesNoSummaryOrRowInSearch() {
        // A long chat has a stable scoped summary with a verified prefix, not a middle-message timestamp.
        fun session(id: String, start: Long, trashed: Boolean) =
            org.ecangi.agent.cleanv2.ChatSession(id, id, (0 until 16).map { i ->
            org.ecangi.agent.cleanv2.components.ChatMessage(if (i % 2 == 0) "user" else "assistant",
                "the dentist moved to Hamra $id $i", start + i) },
            start + 16, trashed)
        val kept = session("kept", 100, false); val gone = session("gone", 200, true)
        fun bound(s: org.ecangi.agent.cleanv2.ChatSession, text: String) =
            org.json.JSONObject().put("covered", 2).put("text", text)
                .put("prefix", ConversationIdentity.fingerprint(s.messages, 2))
        val summaries = org.json.JSONObject()
            .put(ConversationIdentity.sessionKey(kept), bound(kept, "dentist moved (kept)"))
            .put(ConversationIdentity.sessionKey(gone), bound(gone, "dentist moved (gone, verified)"))
            .put("206", org.json.JSONObject().put("covered", 2).put("text", "dentist moved (gone, legacy middle key)"))
            .put("200", org.json.JSONObject().put("covered", 2).put("text", "dentist moved (gone, legacy first key)"))
            .put("999", org.json.JSONObject().put("covered", 2).put("text", "dentist moved (chat deleted for good)"))
        val items = MemorySearch.summaryItems(summaries, listOf(kept, gone)) +
            DeepMemory.conversationRows(listOf(kept, gone), emptySet()).map {
            MemorySearch.Item(Kind.CONVERSATION, it, "c") }
        val found = MemorySearch.search("dentist Hamra", items, limit = 30).map { it.text }
        assertTrue(found.any { "(kept)" in it })
        assertTrue("nothing from the trashed or deleted chat: $found", found.none { "gone" in it || "deleted" in it })
        val restored = MemorySearch.summaryItems(summaries, listOf(kept, gone.copy(trashed = false))).map { it.text }
        assertEquals(setOf("dentist moved (kept)", "dentist moved (gone, verified)"), restored.toSet())
        assertTrue("unbound legacy summaries are quarantined", restored.none { "legacy" in it })
    }

    @Test fun limitAndEmptyInputsAreRespected() {
        assertEquals(3, MemorySearch.search("car", chats(50), limit = 3).size)
        assertEquals(emptyList<MemorySearch.Hit>(), MemorySearch.search("  ", chats(5)))
        assertEquals(emptyList<MemorySearch.Hit>(), MemorySearch.search("car", emptyList()))
    }
}
