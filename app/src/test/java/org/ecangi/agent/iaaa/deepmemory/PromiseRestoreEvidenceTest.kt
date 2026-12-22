package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PromiseRestoreEvidenceTest {
    private fun row(id: String, thread: String = "thread-a") = PromiseRecord(
        id, PromiseKind.OWED_BY_OWNER, "A Reader", "reader@example.invalid", "I will send the notes.",
        null, thread, "message-a", "I will send the notes.", 1L, needsReview = true
    )

    @Test fun reopenedBaselineDetectsMissingAndChangedPromiseWithoutAcceptingPresence() {
        val imported = row("imported")
        val baseline = JSONObject(PromiseRestoreEvidence.capture(emptyList()).toString())
        assertEquals(PromiseRestoreEvidence.Check(1, 0, 0),
            PromiseRestoreEvidence.verify(listOf(imported), listOf(imported), baseline))
        assertEquals(1, PromiseRestoreEvidence.verify(listOf(imported), emptyList(), baseline).missing)
        val changed = imported.copy(needsReview = false)
        assertEquals(1, PromiseRestoreEvidence.verify(listOf(imported), listOf(changed), baseline).missing)
    }

    @Test fun localAliasRetainsOwnerDispositionAndUnrelatedLocalRowsMustSurvive() {
        val imported = row("imported")
        val kept = imported.copy(id = "local", status = PromiseStatus.DISMISSED)
        val unrelated = row("unrelated", "thread-b")
        val baseline = PromiseRestoreEvidence.capture(listOf(kept, unrelated))
        assertFalse(baseline.toString().contains(kept.evidenceQuote))
        assertEquals(PromiseRestoreEvidence.Check(0, 1, 0),
            PromiseRestoreEvidence.verify(listOf(imported), listOf(kept, unrelated), baseline))
        assertEquals(1, PromiseRestoreEvidence.verify(listOf(imported), listOf(kept), baseline).missing)
    }

    @Test fun sameSourcePreservesLocalDispositionButAnotherDeadlineMustExistAfterRestore() {
        val local = row("local").copy(due = java.time.LocalDate.parse("2026-12-22"), status = PromiseStatus.DONE)
        val same = local.copy(id = "different", due = null)
        val second = local.copy(id = "second", sourceMessageId = "message-b",
            due = java.time.LocalDate.parse("2026-12-29"))
        val baseline = PromiseRestoreEvidence.capture(listOf(local))
        assertEquals(PromiseRestoreEvidence.Check(0, 1, 1),
            PromiseRestoreEvidence.verify(listOf(same, second), listOf(local), baseline))
        assertEquals(PromiseRestoreEvidence.Check(1, 1, 0),
            PromiseRestoreEvidence.verify(listOf(same, second), listOf(local, second), baseline))
    }

    @Test fun legacyCheckpointResolvesAliasesOnlyFromProvenUnchangedLocalRows() {
        val local = row("old").copy(due = java.time.LocalDate.parse("2026-12-22"), status = PromiseStatus.DONE)
        val incoming = local.copy(id = "new", due = null)
        val checkpoint = PromiseRestoreEvidence.capture(listOf(local))
        checkpoint.getJSONObject(local.id).apply {
            remove("source")
            put("identity", "legacy-evidence-only-hash")
        }
        assertEquals(PromiseRestoreEvidence.Check(0, 1, 0),
            PromiseRestoreEvidence.verify(listOf(incoming), listOf(local), checkpoint))
        val changed = local.copy(status = PromiseStatus.OPEN)
        assertEquals(0, PromiseRestoreEvidence.verify(listOf(incoming), listOf(changed), checkpoint).preserved)
    }

    @Test fun oldBaselineCannotCertifyPromisesButNoPromisesRetainsLegacyBehavior() {
        assertEquals(1, PromiseRestoreEvidence.verify(listOf(row("incoming")), emptyList(), null).missing)
        assertEquals(PromiseRestoreEvidence.Check(0, 0, 0),
            PromiseRestoreEvidence.verify(emptyList(), emptyList(), null))
    }
}
