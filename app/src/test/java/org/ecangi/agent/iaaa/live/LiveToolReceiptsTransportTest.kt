package org.ecangi.agent.iaaa.live

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveToolReceiptsTransportTest {
    private fun refused(raw: String, tool: LiveTool = LiveTool.SAVE_FILE, started: Boolean = false) =
        LiveToolReceipts.classify(tool, started, null, transportSuccess = false, raw = raw)

    @Test fun anApprovalThatWasNotGivenBlocksWithTheRightReason() {
        listOf("APPROVAL_REQUIRED_OR_DENIED", "DENIED_BY_OWNER", "URL_NOT_FROM_SEARCH_OR_USER_DENIED").forEach {
            val decision = refused(it)
            assertEquals(LivePhase.BLOCKED, decision.phase)
            assertEquals(LiveReason.APPROVAL_NOT_GRANTED, decision.reason)
        }
        assertEquals(LiveReason.APPROVAL_PREVIEW_TOO_LARGE, refused("APPROVAL_PREVIEW_TOO_LARGE").reason)
        assertEquals(LiveReason.OUTSIDE_SCOPE, refused("OUTSIDE_EVIDENCE_SCOPE").reason)
    }

    @Test fun anUnavailableToolBlocksAndBadJsonFails() {
        listOf("FORBIDDEN", "MODULE_DISABLED", "UNKNOWN_TOOL", "FINANCIAL_ACTIONS_DISABLED").forEach {
            assertEquals(LivePhase.BLOCKED, refused(it).phase)
            assertEquals(LiveReason.TOOL_UNAVAILABLE, refused(it).reason)
        }
        val bad = refused("INVALID_ARGUMENT_JSON")
        assertEquals(LivePhase.FAILED, bad.phase)
        assertEquals(LiveReason.INVALID_INPUT, bad.reason)
    }

    @Test fun anUnexplainedFailureIsUnverifiedOnlyWhenAWriteMayHaveHappened() {
        assertEquals(LivePhase.UNVERIFIED, refused("TOOL_FAILED:X", LiveTool.SAVE_FILE, started = true).phase)
        assertEquals(LiveReason.OUTCOME_UNKNOWN, refused("TOOL_FAILED:X", LiveTool.SAVE_FILE, started = true).reason)
        assertEquals(LivePhase.FAILED, refused("TOOL_FAILED:X", LiveTool.READ_FILE, started = true).phase)
        assertEquals(LivePhase.FAILED, refused("TOOL_FAILED:X", LiveTool.SAVE_FILE, started = false).phase)
        assertEquals(LiveReason.TOOL_ERROR, refused("TOOL_FAILED:X", LiveTool.READ_FILE, started = true).reason)
    }

    @Test fun aToolGateRefusalInsideAReceiptBlocks() {
        val stopped = LiveToolReceipts.classify(LiveTool.READ_FILE, true, null, true,
            """{"ok":false,"error":{"code":"STOPPED_BY_OWNER"}}""")
        assertEquals(LivePhase.BLOCKED, stopped.phase)
        assertEquals(LiveReason.CANCELLED, stopped.reason)
        val denied = LiveToolReceipts.classify(LiveTool.READ_FILE, true, null, true,
            """{"ok":false,"error":{"code":"PERMISSION_DENIED"}}""")
        assertEquals(LiveReason.TOOL_UNAVAILABLE, denied.reason)
        val notApproved = LiveToolReceipts.classify(LiveTool.MOVE_PHOTOS, true, null, true,
            """{"ok":false,"error":{"code":"NOT_APPROVED"}}""")
        assertEquals(LiveReason.APPROVAL_NOT_GRANTED, notApproved.reason)
        val failed = LiveToolReceipts.classify(LiveTool.READ_FILE, true, null, true, """{"ok":false}""")
        assertEquals(LivePhase.FAILED, failed.phase)
    }
}
