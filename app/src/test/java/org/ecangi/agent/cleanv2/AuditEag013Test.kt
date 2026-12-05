package org.ecangi.agent.cleanv2

import org.junit.Assert.assertTrue
import org.junit.Test

/** Auditor probe, EAG-013: a trash decision made by the owner must survive a normal screen save. */
class AuditEag013Test {
    @Test fun aTrashDecisionMadeOnScreenIsKeptWhenTheScreenSaves() {
        val onDisk = listOf(ChatSession("s1", "t", emptyList(), 100L, trashed = false))
        val screen = listOf(ChatSession("s1", "t", emptyList(), 100L, trashed = true))
        val merged = ChatHistoryManager.merge(screen, onDisk)
        assertTrue("owner trashed the chat; the save reverted it", merged.single { it.id == "s1" }.trashed)
    }

    @Test fun aRestoreDecisionMadeOnScreenIsKeptWhenTheScreenSaves() {
        val onDisk = listOf(ChatSession("s1", "t", emptyList(), 100L, trashed = true))
        val screen = listOf(ChatSession("s1", "t", emptyList(), 100L, trashed = false))
        val merged = ChatHistoryManager.merge(screen, onDisk)
        assertTrue("owner restored the chat; the save re-trashed it", !merged.single { it.id == "s1" }.trashed)
    }
}
