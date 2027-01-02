package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.GuardFixtures.rec
import org.ecangi.agent.iaaa.execution.StepVerifier.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionOutcomeGuardMoreTest {
    @Test fun composioAndRemoteActionsAreAlwaysActions() {
        assertTrue(ExecutionOutcomeGuard.isAction("composio_execute"))
        assertTrue(ExecutionOutcomeGuard.isAction("mcp_act"))
    }

    @Test fun categoriesDecideWhetherAToolIsAnAction() {
        listOf("recall", "project_list", "project_brief", "read_calendar", "gmail_list", "screen_read", "mcp_read")
            .forEach { assertFalse(it, ExecutionOutcomeGuard.isAction(it)) }
        listOf("screen_tap", "remind_at", "compose_message", "dial", "save_to_file", "task_start")
            .forEach { assertTrue(it, ExecutionOutcomeGuard.isAction(it)) }
    }

    @Test fun anUnclassifiedToolFallsBackToItsPermission() {
        assertFalse(ExecutionOutcomeGuard.isAction("brand_new_tool"))
        assertFalse(ExecutionOutcomeGuard.isAction("brand_new_tool", ToolPermission.READ_ONLY))
        assertTrue(ExecutionOutcomeGuard.isAction("brand_new_tool", ToolPermission.APPROVAL_REQUIRED))
        assertTrue(ExecutionOutcomeGuard.isAction("brand_new_tool", ToolPermission.NATIVE_PAYLOAD_APPROVAL))
    }

    @Test fun aRemoteReplyIsAtBestSentNeverVerified() {
        fun verdict(out: String) = ExecutionOutcomeGuard.verdict(rec("mcp_act", true, out))
        val sent = verdict("""{"native_status":"SENT_REPLY_RECEIVED_EFFECT_UNVERIFIED"}""")
        assertEquals(Status.EXECUTED, sent.status)
        assertEquals(Status.UNCONFIRMED, verdict("""{"native_status":"OUTCOME_UNKNOWN"}""").status)
        assertEquals(Status.FAILED, verdict("""{"native_status":"REFUSED"}""").status)
        assertEquals(Status.FAILED, verdict("not json").status)
        assertEquals(Status.FAILED, verdict("{}").status)
    }

    @Test fun aSavedFileWithoutReadBackIsOnlyPartial() {
        val noReadBack = rec("save_to_file", true, """{"saved":true,"filename":"a.txt","bytes":5,"readBack":false}""")
        val partial = ExecutionOutcomeGuard.verdict(noReadBack)
        assertEquals(Status.PARTIAL, partial.status)
        assertTrue(partial.reason.contains("read-back not established"))
        val noBytes = rec("save_to_file", true, """{"saved":true,"filename":"a.txt","bytes":0,"readBack":false}""")
        assertEquals(Status.FAILED, ExecutionOutcomeGuard.verdict(noBytes).status)
        val failed = rec("save_to_file", false, """{"saved":true,"filename":"a.txt","bytes":5,"readBack":false}""")
        assertEquals(Status.FAILED, ExecutionOutcomeGuard.verdict(failed).status)
    }

    @Test fun assessKeepsActionsAndPresetVerdictsOnly() {
        val read = rec("recall", true, "{}")
        val forced = rec("recall", true, "{}", Status.PARTIAL)
        val action = rec("remind_at", true, "{}", Status.UNCONFIRMED)
        val outcomes = ExecutionOutcomeGuard.assess(listOf(read, forced, action))
        assertEquals(listOf(Status.PARTIAL, Status.UNCONFIRMED), outcomes.map { it.status })
        assertEquals("fixture", outcomes.first().reason)
        assertNull(outcomes.first().filename)
        assertFalse(outcomes.first().saved)
    }

    @Test fun savedFilesAreListedOnceAndOnlyWithSafeNames() {
        fun saved(name: String, id: String) = rec("save_to_file", true,
            """{"saved":true,"filename":${org.json.JSONObject.quote(name)},"bytes":5,"readBack":true}""").copy(id = id)
        val records = listOf(saved("a.pdf", "1"), saved("a.pdf", "2"), saved("b.pdf", "3"),
            saved("dir/c.pdf", "4"), saved("d[1].pdf", "5"), saved("x".repeat(256), "6"), saved("  ", "7"))
        assertEquals(listOf("agent_outputs/a.pdf", "agent_outputs/b.pdf"), ExecutionOutcomeGuard.savedFiles(records))
        val outcome = ExecutionOutcomeGuard.assess(records.take(1)).single()
        assertTrue(outcome.saved)
        assertTrue(outcome.readBack)
        assertFalse(outcome.contentVerified)
    }

    @Test fun aVerifiedTextFileMarksItsContentVerified() {
        val record = rec("save_to_file", true, """{"saved":true,"filename":"n.txt","bytes":5,"readBack":true}""")
        val outcome = ExecutionOutcomeGuard.assess(listOf(record)).single()
        assertEquals(Status.VERIFIED, outcome.status)
        assertTrue(outcome.contentVerified)
        assertEquals("n.txt", outcome.filename)
    }

    @Test fun equallyNamedOutputsFromDifferentToolsKeepBothExactReferences() {
        val saved = rec("save_to_file", true, """{"saved":true,"filename":"report.pdf","bytes":50,"readBack":true}""")
        val receipt = org.ecangi.agent.iaaa.documents.DocumentProof.receipt(
            org.ecangi.agent.iaaa.documents.DocumentFiles.Receipt(
            "created/report.pdf", 80, emptyList(), true, false, "a".repeat(64)))
        val created = rec("create_document", true, receipt.toString())
        assertEquals(listOf("agent_outputs/report.pdf", "created/report.pdf"),
            ExecutionOutcomeGuard.savedFiles(listOf(saved, created)))
    }

    @Test fun malformedDocumentReceiptCannotCreateAnOutputCardThatPointsAtAnExistingFile() {
        val fake = rec("create_document", true, """{"saved":true,"filename":"report.pdf","bytes":80,"readBack":true}""")
        assertTrue(ExecutionOutcomeGuard.savedFiles(listOf(fake)).isEmpty())
    }

    @Test fun provenOrRunOnlyActionsLeaveTheAnswerUntouched() {
        val verified = rec("save_to_file", true, """{"saved":true,"filename":"n.txt","bytes":5,"readBack":true}""")
        val ran = rec("open_app", true, "{}", Status.EXECUTED)
        assertEquals("model prose", GuardFixtures.text(listOf(verified), "Save it"))
        assertEquals("model prose", GuardFixtures.text(listOf(ran), "Open it"))
        assertEquals("model prose", GuardFixtures.text(emptyList(), "Hello there"))
    }

    @Test fun theRenderedMarkerIsOnlySetByTheNativeRenderer() {
        val record = rec("open_app", true, "{}", Status.UNCONFIRMED)
        assertFalse(ExecutionOutcomeGuard.alreadyRendered(listOf(record)))
        val answer = ExecutionOutcomeGuard.apply(AgentAnswer("x", listOf(record), 1), listOf(record), listOf(record),
            "Open it", false)
        assertTrue(ExecutionOutcomeGuard.alreadyRendered(answer.toolResults))
        assertEquals(1, answer.toolResults.size)
    }
}
