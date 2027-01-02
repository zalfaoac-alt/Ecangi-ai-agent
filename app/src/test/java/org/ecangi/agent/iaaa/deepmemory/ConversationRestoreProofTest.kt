package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatBranch
import org.ecangi.agent.cleanv2.ChatBranches
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationRestoreProofTest {
    private fun chat(id: String, vararg messages: ChatMessage) = ChatSession(id, "Synthetic $id", messages.toList(), 10,
        trashed = true, trashRevision = 3, project = "Private")
    private fun baseline(vararg sessions: ChatSession) = JSONObject().also {
        ConversationRestoreProof.capture(it, sessions.toList()) }

    @Test fun metadataAndLocalOnlyConversationCannotDisappearUndetected() {
        val old = chat("local", ChatMessage("user", "local message", 1))
        val incoming = chat("remote", ChatMessage("user", "remote message", 2))
        val corrupted = incoming.copy(trashed = false, trashRevision = 0, project = "")
        val bad = ConversationRestoreProof.check(listOf(incoming), listOf(corrupted), baseline(old))
        assertEquals(2, bad.sessionsMissing)
        assertEquals(1, bad.messagesMissing)
        val good = ConversationRestoreProof.check(listOf(incoming), listOf(old, incoming), baseline(old))
        assertEquals(0, good.sessionsMissing)
        assertEquals(0, good.messagesMissing)
    }

    @Test fun sameIdentityCanRepresentTwoOccurrencesAndMergeMustRetainThem() {
        val m = ChatMessage("user", "identical synthetic message", 1)
        val one = chat("S", m)
        val two = chat("S", m, m)
        val missing = ConversationRestoreProof.check(listOf(two), listOf(one), baseline(one))
        assertEquals(1, missing.messagesMissing)
        val merged = BackupContent.mergeSessions(listOf(one), listOf(two))
        assertEquals(2, merged.single().messages.size)
        assertEquals(merged, BackupContent.mergeSessions(merged, listOf(two)))
        val proof = ConversationRestoreProof.check(listOf(two), merged, baseline(one))
        assertEquals(0, proof.messagesMissing)
        assertEquals(1, proof.restored)
        assertEquals(1, proof.preserved)
    }

    @Test fun aBranchWithTwoIdenticalOccurrencesIsNotWhollyRepresentedByOneLiveMessage() {
        val m = ChatMessage("user", "identical branch fixture", 1)
        val branch = ChatBranch(0, listOf(m, m))
        assertEquals(listOf(branch), ChatBranches.join(listOf(m), emptyList(), listOf(branch)))
        assertTrue(ChatBranches.join(listOf(m, m), emptyList(), listOf(branch)).isEmpty())
    }

    @Test fun existingOwnerMetadataIsPreservedEvenIfBackupDiffers() {
        val mine = chat("S", ChatMessage("user", "my words", 1))
        val other = mine.copy(title = "Other title", project = "", trashed = false, trashRevision = 0)
        val merged = BackupContent.mergeSessions(listOf(mine), listOf(other))
        assertEquals(0, ConversationRestoreProof.check(listOf(other), merged, baseline(mine)).sessionsMissing)
        assertEquals(1, ConversationRestoreProof.check(listOf(other), listOf(other), baseline(mine)).sessionsMissing)
    }

    @Test fun incomingDetailsOfAnExistingConversationCannotBeLostAndCalledRestored() {
        val a = ChatMessage("assistant", "saved", 1, outputs = listOf("created/a.pdf"))
        val b = a.copy(outputs = listOf("created/b.pdf"))
        val local = chat("S", a)
        val incoming = chat("S", b)
        assertTrue(ConversationRestoreProof.check(listOf(incoming), listOf(local), baseline(local)).messagesMissing > 0)
        val merged = BackupContent.mergeSessions(listOf(local), listOf(incoming))
        assertEquals(setOf("created/a.pdf", "created/b.pdf"), merged.single().messages.flatMap { it.outputs }.toSet())
        assertEquals(0, ConversationRestoreProof.check(listOf(incoming), merged, baseline(local)).messagesMissing)
        assertEquals(merged, BackupContent.mergeSessions(merged, listOf(incoming)))
    }
}
