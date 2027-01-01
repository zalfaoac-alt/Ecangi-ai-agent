package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** DeepMemory's recall helpers (split from DeepMemory.kt into DeepMemoryRecall.kt; behaviour unchanged). */
class DeepMemoryRecallTest {
    @Test fun derivedFactsFollowTheirNoteAndIndependentFactsStay() {
        val derived = FactStore.Fact("d", "city: Beirut", FactStore.Kind.FACT, 1, 1, source = "notes",
            origin = "note:n1")
        val own = FactStore.Fact("o", "works as an engineer", FactStore.Kind.FACT, 1, 1, source = "owner")
        assertEquals(listOf("d", "o"), DeepMemory.withoutOrphans(listOf(derived, own), setOf("n1")).map { it.id })
        assertEquals(listOf("o"), DeepMemory.withoutOrphans(listOf(derived, own), setOf("other")).map { it.id })
        assertEquals(listOf("o"), DeepMemory.withoutOrphans(listOf(derived, own), null).map { it.id })
    }

    @Test fun savedNotesHoldingASecretNeverEnterTheContext() {
        val notes = DeepMemory.contextNotes("bank", listOf("bank: password: Hunter2xyz",
            "bank: Banque Libano-Française"))
        assertFalse(notes.any { it.contains("Hunter2xyz") })
        assertTrue(notes.any { it.contains("Libano") })
    }

    @Test fun trashedConversationsGiveNoRows() {
        val live = ChatSession("live", "t", listOf(ChatMessage("user", "quasar", 1), ChatMessage("assistant", "ok", 2)),
            2)
        val gone = ChatSession("gone", "t", listOf(ChatMessage("user", "nebula", 3), ChatMessage("assistant", "ok", 4)),
            4, trashed = true)
        val rows = DeepMemory.conversationRefs(listOf(live, gone), emptySet())
        assertEquals(listOf("chat:live:1"), rows.map { it.first })
        assertEquals(rows.map { it.second }, DeepMemory.conversationRows(listOf(live, gone), emptySet()))
    }
}
