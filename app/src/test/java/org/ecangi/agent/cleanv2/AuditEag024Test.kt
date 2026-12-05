package org.ecangi.agent.cleanv2

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.documents.DocumentsModule
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Test

/** Auditor probe, EAG-024: refusing an unseen body is consent-safe; the refusal must not be silent for the owner. */
class AuditEag024Test {
    @Test fun aLongDocumentIsRefusedWithoutAShownPreview() = runBlocking {
        val approval = SessionToolApproval(toolLookup = { DocumentsModule.approvalPreview(it) })
        val big = JSONObject().put("body", "x".repeat(25_000))
        val args = JSONObject().put("title", "T").put("format", "docx").put("content", big)
        assertFalse(approval.approved(NativeToolCall("d1", "create_document", args.toString()), args))
        assertFalse("nothing was shown to the owner", approval.pending.value != null)
    }

    @Test fun anOversizedRememberIsRefusedInsteadOfTruncated() = runBlocking {
        val approval = SessionToolApproval()
        val args = JSONObject().put("key", "k").put("value", "y".repeat(20_001))
        assertFalse(approval.approved(NativeToolCall("r1", "remember", args.toString()), args))
    }
}
