package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.live.LiveEvidence
import org.ecangi.agent.iaaa.live.LiveEvidenceKind
import org.ecangi.agent.iaaa.live.LiveExecutionEvent
import org.ecangi.agent.iaaa.live.LivePhase
import org.ecangi.agent.iaaa.live.LiveTool
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveWorkspacePanelTest {
    private fun event(tool: LiveTool, phase: LivePhase, kind: LiveEvidenceKind? = null, bytes: Long? = null) =
        LiveExecutionEvent("turn", "call", tool, phase, 123L, kind?.let { LiveEvidence(it, bytes = bytes) })

    @Test fun workspaceRejectsSuccessWithoutTheMatchingReceipt() {
        assertEquals(LivePhase.UNVERIFIED, liveDisplayPhase(event(LiveTool.SAVE_FILE, LivePhase.VERIFIED)))
        assertEquals(LivePhase.UNVERIFIED,
            liveDisplayPhase(event(LiveTool.SAVE_FILE, LivePhase.VERIFIED, LiveEvidenceKind.LOCAL_TEXT_READ)))
        assertEquals(LivePhase.UNVERIFIED,
            liveDisplayPhase(event(LiveTool.SAVE_FILE, LivePhase.VERIFIED, LiveEvidenceKind.TEXT_READ_BACK)))
        assertEquals(LivePhase.VERIFIED,
            liveDisplayPhase(event(LiveTool.SAVE_FILE, LivePhase.VERIFIED, LiveEvidenceKind.TEXT_READ_BACK,
            bytes = 120)))
    }

    @Test fun structureOnlyCannotBePresentedAsTheWholeFileVerified() {
        assertEquals(LivePhase.UNVERIFIED,
            liveDisplayPhase(event(LiveTool.SAVE_FILE, LivePhase.VERIFIED, LiveEvidenceKind.PDF_STRUCTURE)))
        assertEquals(LivePhase.OBSERVED,
            liveDisplayPhase(event(LiveTool.CREATE_DOCUMENT, LivePhase.OBSERVED, LiveEvidenceKind.DOCUMENT_STRUCTURE)))
        assertEquals(LivePhase.FAILED,
            liveDisplayPhase(event(LiveTool.CREATE_DOCUMENT, LivePhase.FAILED, LiveEvidenceKind.TEXT_READ_BACK)))
    }
}
