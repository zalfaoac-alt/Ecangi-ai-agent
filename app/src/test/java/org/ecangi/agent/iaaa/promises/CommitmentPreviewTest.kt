package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.cleanv2.components.ApprovalWords
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CommitmentPreviewTest {
    private val promise = PromiseRecord("p-1", PromiseKind.OWED_BY_OWNER, "سامر", "", "إرسال التقرير",
        LocalDate.of(2026, 12, 27), "t", "m", "سأرسل التقرير", 0L)
    private val done = JSONObject("""{"id":"p-1","action":"DONE"}""")

    @Test fun theWindowNamesThePersonAndThePromiseInsteadOfACode() {
        val shown = CommitmentPreview { id -> promise.takeIf { it.id == id } }.preview(done)
        assertEquals("commitment_decide", shown.target)
        val lines = ApprovalWords.lines(shown.text, true)!!.lines().toSet()
        assertEquals(setOf("الشخص: سامر", "العنوان: إرسال التقرير", "التاريخ: 27/12/2026", "القرار: أُنجز"), lines)
    }

    @Test fun anUnknownCommitmentIsShownWholeSoNothingIsHidden() {
        val shown = CommitmentPreview { null }.preview(done)
        assertTrue(ApprovalWords.lines(shown.text, false)!!.contains("Internal code: p-1"))
    }
}
