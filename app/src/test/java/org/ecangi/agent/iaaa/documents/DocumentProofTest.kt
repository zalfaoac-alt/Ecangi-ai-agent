package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.execution.StepVerifier.Status
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The typed receipt that create_document returns: only a complete, consistent receipt proves the published file. */
class DocumentProofTest {
    private fun receipt(name: String = "notes.docx", content: Boolean = true, readBack: Boolean = true) = JSONObject()
        .put("receipt", "document-published-readback-v1").put("saved", true).put("file", "created/$name")
        .put("filename", name).put("format", name.substringAfterLast('.')).put("bytes", 2048)
        .put("readBack", readBack).put("sha256", "a".repeat(64)).put("verified", content).put("content_verified",
            content)

    @Test fun aCompleteReceiptWithVerifiedContentIsProven() =
        assertEquals(Status.VERIFIED, DocumentProof.verdict(receipt(), "docx").status)

    @Test fun aMissingOrFailedReceiptIsNeverDone() {
        assertEquals(Status.FAILED, DocumentProof.verdict(null).status)
        assertEquals(Status.FAILED, DocumentProof.verdict(JSONObject().put("saved", false)).status)
        assertEquals(Status.FAILED, DocumentProof.verdict(JSONObject().put("saved", true)).status)
    }

    @Test fun reopenedStructureWithoutContentCheckIsNotVerified() {
        assertEquals(Status.UNCONFIRMED, DocumentProof.verdict(receipt("notes.pdf", content = false), "pdf").status)
        assertEquals(Status.PARTIAL, DocumentProof.verdict(receipt(content = false, readBack = false), "docx").status)
    }

    @Test fun aReceiptForAnotherFormatOrPathIsRejected() {
        assertEquals(Status.UNCONFIRMED, DocumentProof.verdict(receipt(), "xlsx").status)
        assertNull(DocumentProof.parse(receipt().put("file", "../notes.docx")))
        assertNull(DocumentProof.parse(receipt().put("sha256", "short")))
    }
}
