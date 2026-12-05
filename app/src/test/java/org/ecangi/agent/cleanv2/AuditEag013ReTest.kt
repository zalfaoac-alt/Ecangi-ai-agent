package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Auditor re-test, EAG-013 at d4d3923: the owner's trash decision is committed on its own path. */
class AuditEag013ReTest {
    private fun s(trashed: Boolean, rev: Long) = ChatSession("s1", "t", emptyList(), 100L, trashed, rev)

    @Test fun aTrashDecisionIsCommittedWithANewRevision() {
        var disk = listOf(s(false, 0))
        val out = ChatHistoryManager.commitTrashDecision(s(false, 0), true, { disk }, { disk = it; true })
        assertNotNull(out)
        assertTrue(disk.single().trashed)
        assertEquals(1L, disk.single().trashRevision)
    }

    @Test fun aNormalScreenSaveDoesNotRevertACommittedTrash() {
        val merged = ChatHistoryManager.merge(listOf(s(false, 0)), listOf(s(true, 1)))
        assertTrue("a plain save from a stale screen re-opened a trashed chat", merged.single().trashed)
    }

    @Test fun aStaleTrashOrRestoreIsRefused() {
        var disk = listOf(s(true, 1))
        val stale = ChatHistoryManager.commitTrashDecision(s(false, 0), true, { disk }, { disk = it; true })
        assertNull("stale dialog reversed a newer decision", stale)
        assertTrue(disk.single().trashed)
    }

    @Test fun aFailedWriteIsNotReportedAsSaved() {
        val disk = listOf(s(false, 0))
        val out = ChatHistoryManager.commitTrashDecision(s(false, 0), true, { disk }, { false })
        assertNull("a failed write was reported as success", out)
    }
}
