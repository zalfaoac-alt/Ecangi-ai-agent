package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Health
import org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Outcome
import org.ecangi.agent.iaaa.deepmemory.MemorySearch.Item
import org.ecangi.agent.iaaa.deepmemory.MemorySearch.Kind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure parts of MemorySearch: argument guards, the limit, summary eligibility and the authority outcomes. */
class MemorySearchMoreTest {
    private fun fact(id: String, text: String, status: FactStore.Status = FactStore.Status.CONFIRMED) =
        FactStore.Fact(id, text, FactStore.Kind.FACT, 1, 1, status = status)

    private fun item(f: FactStore.Fact) = Item(Kind.FACT, f.text, "fact:${f.id}")

    private fun rank(facts: List<FactStore.Fact>, health: Health = Health(), extra: List<Item> = emptyList()) =
        MemorySearch.rank("Sidon", facts.map(::item) + extra, facts, KnowledgeAuthority.resolve(facts), health)

    @Test fun blankQueryNoItemsOrNoLimitReturnNothing() {
        val items = listOf(Item(Kind.NOTE, "dentist: Hamra", "n"))
        assertTrue(MemorySearch.search("   ", items).isEmpty())
        assertTrue(MemorySearch.search("dentist", emptyList()).isEmpty())
        assertTrue(MemorySearch.search("dentist", items, limit = 0).isEmpty())
        assertTrue(MemorySearch.search("dentist", items, limit = -3).isEmpty())
    }

    @Test fun theLimitCutsTheInterleavedResultAndKeepsTheBestOfEachKindFirst() {
        val items = listOf(
            Item(Kind.NOTE, "dentist: Dr. Haddad, Hamra", "n"),
            Item(Kind.FACT, "the owner's dentist is in Hamra", "f"),
            Item(Kind.PROJECT, "Project clinic move: find a dentist closer to home", "p"))
        val two = MemorySearch.search("dentist", items, limit = 2)
        assertEquals(2, two.size)
        assertTrue(two.all { it.rank == 1 })
        assertEquals(3, MemorySearch.search("dentist", items, limit = 50).size)
    }

    @Test fun summariesOfLiveChatsOnlyAreSearchableAndSecretsAreMasked() {
        val kept = ChatSession("k", "kept", listOf(ChatMessage("user", "a", 100), ChatMessage("assistant", "b", 101),
            ChatMessage("user", "c", 102)), 102)
        val gone = ChatSession("g", "gone", listOf(ChatMessage("user", "d", 200)), 200, trashed = true)
        val secret = kept.copy(id = "secret")
        val blank = kept.copy(id = "blank")
        fun bound(session: ChatSession, text: String) =
            JSONObject().put("text", text).put("covered", session.messages.size)
                .put("prefix", ConversationIdentity.fingerprint(session.messages, session.messages.size))
        val all = JSONObject()
            .put(ConversationIdentity.sessionKey(kept), bound(kept, "dentist moved to Hamra"))
            .put(ConversationIdentity.sessionKey(blank), bound(blank, "   "))
            .put(ConversationIdentity.sessionKey(secret), bound(secret, "the password: hunter22 was said"))
            .put(ConversationIdentity.sessionKey(gone), bound(gone, "trashed chat summary"))
            .put("100", JSONObject().put("text", "ambiguous legacy summary").put("covered", 1))
            .put("999", JSONObject().put("text", "orphan summary").put("covered", 1))
        val found = MemorySearch.summaryItems(all, listOf(kept, gone, secret, blank))
        assertEquals(setOf("summary:${ConversationIdentity.sessionKey(kept)}",
            "summary:${ConversationIdentity.sessionKey(secret)}"), found.map { it.ref }.toSet())
        assertTrue(found.all { it.kind == Kind.SUMMARY })
        assertFalse(found.any { it.text.contains("hunter22") })
        assertTrue(MemorySearch.summaryItems(all, emptyList()).isEmpty())
    }

    @Test fun aConfirmedHitIsFoundAndAProvisionalOnlyHitIsUnverified() {
        val sure = rank(listOf(fact("a", "The owner lives in Sidon")))
        assertEquals(Outcome.FOUND, sure.outcome)
        assertEquals(listOf("fact:a"), sure.hits.map { it.ref })
        assertTrue(sure.unreadable.isEmpty())
        val doubtful = rank(listOf(fact("b", "The owner lives in Sidon", FactStore.Status.PROVISIONAL)))
        assertEquals(Outcome.UNVERIFIED, doubtful.outcome)
        val withNote = rank(listOf(fact("b", "The owner lives in Sidon", FactStore.Status.PROVISIONAL)),
            extra = listOf(Item(Kind.NOTE, "city: Sidon", "note:1")))
        assertEquals(Outcome.FOUND, withNote.outcome)
    }

    @Test fun noMatchIsNotFoundAndAnUnreadableStoreMakesItPartial() {
        val none = rank(listOf(fact("a", "The owner likes Arabic coffee")))
        assertEquals(Outcome.NOT_FOUND, none.outcome)
        assertTrue(none.hits.isEmpty())
        val partial = rank(listOf(fact("a", "The owner likes Arabic coffee")), Health(unreadable = listOf("projects")))
        assertEquals(Outcome.PARTIAL, partial.outcome)
        assertEquals(listOf("projects"), partial.unreadable)
    }

    @Test fun storeHealthDecidesTheOutcomeBeforeAnyHit() {
        val facts = listOf(fact("a", "The owner lives in Sidon"))
        assertEquals(Outcome.RESTORE_PENDING, rank(facts, Health(restorePending = true)).outcome)
        assertEquals(Outcome.UNAVAILABLE, rank(facts, Health(unavailable = true)).outcome)
        assertEquals(Outcome.CORRUPTED, rank(facts, Health(corrupted = true)).outcome)
        assertEquals(Outcome.PARTIAL, rank(facts, Health(unreadable = listOf("sources"))).outcome)
    }

    @Test fun aHitOnASupersededRecordReturnsTheRecordThatStandsNow() {
        val old = fact("old", "The owner lives in Sidon", FactStore.Status.SUPERSEDED)
        val now = fact("new", "The owner lives in Tyre")
        val res = KnowledgeAuthority.Resolution(listOf(now), listOf(old), emptyList(), mapOf("old" to now))
        val r = MemorySearch.rank("Sidon", listOf(item(old)), listOf(old, now), res, Health())
        assertEquals(listOf("fact:new"), r.hits.map { it.ref })
        assertTrue(r.hits.single().text.contains("Tyre"))
        assertTrue(r.hits.single().text.contains("replaces fact:old"))
        assertEquals(Outcome.FOUND, r.outcome)
    }

    @Test fun aReplacementOutsideTheDisclosedRecordsIsNeverShownAndTheGapIsSaid() {
        val old = fact("old", "The owner lives in Sidon", FactStore.Status.SUPERSEDED)
        val hidden = fact("new", "The owner lives in Tyre")
        val res = KnowledgeAuthority.Resolution(listOf(hidden), listOf(old), emptyList(), mapOf("old" to hidden))
        val r = MemorySearch.rank("Sidon", listOf(item(old)), listOf(old), res, Health())
        assertTrue(r.hits.isEmpty())
        assertTrue(r.unreadable.contains(KnowledgeAuthority.UNDISCLOSED))
        assertEquals(Outcome.PARTIAL, r.outcome)
    }

    @Test fun nonFactItemsPassThroughRankUntouched() {
        val r = MemorySearch.rank("Sidon", listOf(Item(Kind.NOTE, "city: Sidon", "note:7")), emptyList(),
            KnowledgeAuthority.resolve(emptyList()), Health())
        assertEquals(listOf("note:7"), r.hits.map { it.ref })
        assertEquals(Kind.NOTE, r.hits.single().kind)
        assertEquals(Outcome.FOUND, r.outcome)
        assertEquals(null, r.notes)
    }
}
