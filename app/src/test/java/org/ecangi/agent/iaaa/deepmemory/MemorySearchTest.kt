package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.MemorySearch.Item
import org.ecangi.agent.iaaa.deepmemory.MemorySearch.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Memory unification step 4: one search over every kind of memory. Synthetic records only. */
class MemorySearchTest {
    private fun chats(n: Int) = (1..n).map { Item(Kind.CONVERSATION, "[2026-0${1 + it % 9}-01] Owner: my car needs a service $it | Eagle: ok", "chat:$it") }

    @Test fun aSingleNoteIsNotHiddenByYearsOfChatsAboutTheSameThing() {
        val items = chats(500) + Item(Kind.NOTE, "car: the car insurance renews on 3 March", "note:1")
        val hits = MemorySearch.search("when does my car insurance renew", items, limit = 5)
        assertTrue(hits.any { it.kind == Kind.NOTE && it.ref == "note:1" })
        assertEquals("the best of each kind comes first", setOf(Kind.NOTE, Kind.CONVERSATION), hits.take(2).map { it.kind }.toSet())
    }

    @Test fun everyKindThatMatchesIsRepresentedBeforeAnySecondBest() {
        val items = listOf(
            Item(Kind.NOTE, "dentist: Dr. Haddad, Hamra", "n"), Item(Kind.NOTE, "dentist bill paid", "n2"),
            Item(Kind.FACT, "the owner's dentist is in Hamra", "f"),
            Item(Kind.PROJECT, "Project clinic move: find a dentist closer to home", "p"),
            Item(Kind.SUMMARY, "We discussed the dentist appointment and the bill", "s"),
            Item(Kind.CONVERSATION, "[2026-11-02] Owner: book the dentist | Eagle: done", "c"),
            Item(Kind.SOURCE, "https://clinic.example/dentist (read 2026-11-02)", "src"))
        val hits = MemorySearch.search("dentist", items, limit = 10)
        assertEquals(Kind.entries.toSet(), hits.take(6).map { it.kind }.toSet())
        assertTrue(hits.take(6).all { it.rank == 1 })
        assertEquals(Kind.NOTE, hits.last().kind); assertEquals(2, hits.last().rank); assertEquals(7, hits.size)
    }

    @Test fun unrelatedMemoryIsNeverReturned() {
        val items = listOf(Item(Kind.NOTE, "wifi: router in the hall", "n"), Item(Kind.FACT, "likes Arabic coffee", "f"))
        assertEquals(emptyList<MemorySearch.Hit>(), MemorySearch.search("passport renewal date", items))
    }

    @Test fun wordFormsAcrossArabicAreFound() {
        val items = listOf(Item(Kind.NOTE, "السيارة: موعد الميكانيكي يوم الخميس", "n"), Item(Kind.FACT, "يحب القهوة", "f"))
        val hits = MemorySearch.search("وين سيارتي؟ شو موعد الميكانيكي", items)
        assertEquals(listOf("n"), hits.map { it.ref })
    }

    @Test fun notesEnteringTheAutomaticContextPassTheSameGatesAsFacts() {
        val notes = listOf("bank: password is Zx9pq-77", "bank: card 4111 1111 1111 1111", "bank: branch in Hamra opens at 8",
            "loan: the car loan payment is due on the 5th")
        assertEquals("secrets never enter", listOf("bank: branch in Hamra opens at 8"), DeepMemory.contextNotes("when does the bank branch open", notes))
        assertTrue(Sensitivity.isSensitive(notes[3]))
        assertEquals("a sensitive note only when asked about", listOf(notes[3]), DeepMemory.contextNotes("when is my loan payment due", notes))
        assertEquals(emptyList<String>(), DeepMemory.contextNotes("what's the weather", notes))
    }

    @Test fun limitAndEmptyInputsAreRespected() {
        assertEquals(3, MemorySearch.search("car", chats(50), limit = 3).size)
        assertEquals(emptyList<MemorySearch.Hit>(), MemorySearch.search("  ", chats(5)))
        assertEquals(emptyList<MemorySearch.Hit>(), MemorySearch.search("car", emptyList()))
    }
}
