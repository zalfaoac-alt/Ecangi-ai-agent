package org.ecangi.agent.iaaa.documents

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DocumentsModuleTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun module() = DocumentsModule(DocumentFiles(tmp.root,
        { file, _, _ -> file.writeText("Broken PDF"); 1 }, { 1 }))

    @Test fun moduleAdvertisesReversibleCreationAndShowsTheApprovalPreview() {
        val module = module()
        assertEquals("documents", module.id)
        assertEquals(ModuleRisk.LOW, module.risk)
        assertEquals(ToolPermission.APPROVAL_REQUIRED, module.toolPermissions["create_document"])
        assertEquals(ActionGate.Category.DEVICE_REVERSIBLE, ActionGate.categoryOf("create_document"))
        val args = JSONObject("""{"format":"md","title":"ملاحظات","content":{"blocks":[{"type":"paragraph","text":"سطر أول"}]}}""")
        val preview = DocumentsModule.approvalPreview("create_document")!!.preview(args)
        assertEquals("ملاحظات (md)", preview.target)
        assertEquals("سطر أول", preview.text)
    }

    @Test fun documentModuleDoesNotAuthorizeContentBeyondWhatTheDialogCanShow() = runBlocking {
        val paragraph = org.json.JSONArray().put(JSONObject().put("type", "paragraph")
            .put("text", "a".repeat(SessionToolApproval.PREVIEW_LIMIT) + " unique final words"))
        val args = JSONObject().put("format", "md").put("title", "Fixture")
            .put("content", JSONObject().put("blocks", paragraph))
        val gate = SessionToolApproval(toolLookup = { DocumentsModule.approvalPreview(it) })
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            gate.approved(NativeToolCall("fixture", "create_document", args.toString()), args)
        }
        gate.pending.value?.let { gate.decide(it.id, true) }
        assertFalse(result.await())
        assertNull(gate.pending.value)
    }

    @Test fun toolReportsProofOnlyAfterTheFileWasReopenedSuccessfully() = runBlocking {
        val tool = module().tools.first()
        val args = JSONObject("""{"format":"html","title":"Garden","content":{"blocks":[{"type":"paragraph","text":"Mint"}]}}""")
        val ok = JSONObject(tool.execute(args))
        assertTrue(ok.getBoolean("saved"))
        assertTrue(ok.getBoolean("verified"))
        assertTrue(ok.getLong("bytes") > 0)
        assertEquals("created/Garden.html", ok.getString("file"))
        val failed = JSONObject(tool.execute(args.put("format", "pdf")))
        assertFalse(failed.getBoolean("saved"))
        assertFalse(failed.getBoolean("verified"))
        assertTrue(failed.getJSONArray("checks").length() > 0)
    }

    @Test fun explicitWritingAndApprovalAreRequiredAndInquiryCannotReuseEarlierPermission() {
        val asks = listOf("اعملي ملف Excel", "Please draft an HTML report", "Fais-moi un tableau")
        val denies = listOf("لا تعمل ملف", "don't make a report", "Ne fais pas de document", "شو يعني PDF؟",
            "Make sure not to create a report", "Create no PDF", "Write about Word",
            "Can you tell me how to create a file?")
        for (text in asks) {
            assertTrue(text, PhoneIntents.ownerAsked("create_document", PhoneIntents.Owner(text)))
            assertTrue(text, ActionGate.decide(ActionGate.Request("create_document", text, "", true, false)).allowed)
        }
        for (text in denies) {
            assertFalse(text, PhoneIntents.ownerAsked("create_document", PhoneIntents.Owner(text, asks.first())))
        }
        assertTrue("it stays inside the phone", ActionGate.decide(ActionGate.Request("create_document", asks.first(),
            "", false, false)).allowed)
        assertFalse(ActionGate.decide(ActionGate.Request("create_document", asks.first(), "", true, true)).allowed)
    }

    /** Real local DOCX write with Arabic title: the produced receipt and live classifier must agree. */
    @Test fun realArabicWordDocumentReturnsReopenedFileProofAcceptedByWorkspace() = runBlocking {
        val args = JSONObject("""{"format":"docx","title":"ملاحظات","content":{"blocks":[{"type":"paragraph","text":"محتوى تجريبي مستقل"}]}}""")
        val receipt = JSONObject(module().tools.first().execute(args))
        assertTrue(receipt.toString(), receipt.getBoolean("saved"))
        assertTrue(receipt.getBoolean("verified"))
        val actual = java.io.File(tmp.root, receipt.getString("file"))
        assertTrue(actual.isFile)
        assertEquals("ملاحظات.docx", actual.name)
        assertEquals(actual.length(), receipt.getLong("bytes"))
        assertTrue(actual.length() > 0)
        val checks = OfficeContentVerifier.verify(DocumentRequest.parse(args), actual)
        assertTrue(checks.isNotEmpty())
        val tool = org.ecangi.agent.iaaa.live.LiveTool.CREATE_DOCUMENT
        val decision = org.ecangi.agent.iaaa.live.LiveToolReceipts.classify(tool, true,
            org.ecangi.agent.iaaa.live.LiveToolReceipts.target(tool, args), true, receipt.toString())
        assertEquals("A real independently reopened DOCX must not be reported as missing proof",
            org.ecangi.agent.iaaa.live.LivePhase.VERIFIED, decision.phase)
        assertEquals(actual.name, decision.evidence?.displayName)
        assertEquals(actual.name, receipt.getString("filename"))
        assertTrue(receipt.getBoolean("readBack"))
    }

    /** A structurally readable PDF containing an empty page is not proof of the requested text. */
    @Test fun blankPdfWithMatchingPageCountIsNeverContentVerified() = runBlocking {
        val module = DocumentsModule(DocumentFiles(tmp.root, { file, _, _ ->
            val body = StringBuilder("%PDF-1.4\n")
            val objects = listOf(
                "<< /Type /Catalog /Pages 2 0 R >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << >> /Contents 4 0 R >>",
                "<< /Length 0 >>\nstream\nendstream"
            )
            val offsets = mutableListOf<Int>()
            objects.forEachIndexed { i, obj ->
                offsets.add(body.length)
                body.append(i + 1).append(" 0 obj\n").append(obj).append("\nendobj\n")
            }
            val xref = body.length
            body.append("xref\n0 5\n0000000000 65535 f \n")
            offsets.forEach { body.append(it.toString().padStart(10, '0')).append(" 00000 n \n") }
            body.append("trailer\n<< /Size 5 /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n")
            file.writeText(body.toString(), Charsets.US_ASCII)
            1
        }, { 1 })) // Injected page count reader: deliberately no text extraction.
        val args = JSONObject("""{"format":"pdf","title":"Fixture","content":{"blocks":[{"type":"paragraph","text":"Requested text must be present"}]}}""")
        val receipt = JSONObject(module.tools.first().execute(args))
        assertTrue(receipt.toString(), receipt.getBoolean("saved"))
        assertTrue(receipt.getBoolean("readBack"))
        assertEquals(false, receipt.get("content_verified"))
        val actual = java.io.File(tmp.root, receipt.getString("file"))
        assertTrue(actual.isFile)
        assertEquals(actual.length(), receipt.getLong("bytes"))
        val record = org.ecangi.agent.iaaa.ReturnedToolResult.record("pdf-fixture", "create_document",
            receipt.toString())
        assertEquals(org.ecangi.agent.iaaa.execution.StepVerifier.Status.UNCONFIRMED,
            org.ecangi.agent.iaaa.ExecutionOutcomeGuard.assess(listOf(record)).single().status)
    }

    /** ATT-25: a copy of another project's file cannot be made either. */
    @Test fun aFileOfAnotherProjectIsNotEdited() = runBlocking {
        java.io.File(tmp.root, "rent.md").writeText("private words")
        val module = DocumentsModule(DocumentFiles(tmp.root, { _, _, _ -> 1 }, { 1 })) { it != "rent.md" }
        val out = module.tools.first { it.definition.name == "edit_document" }.execute(
            JSONObject().put("file", "rent.md"))
        assertEquals("error", JSONObject(out).getString("status"))
        assertEquals(listOf("rent.md"), tmp.root.list()!!.toList())
    }

    @Test fun listingDocumentsCannotRevealNamesOfFilesOutsideTheCurrentScope() = runBlocking {
        val files = DocumentFiles(tmp.root, { _, _, _ -> 1 }, { 1 })
        java.io.File(files.authored(), "ordinary.md").writeText("ordinary")
        java.io.File(files.authored(), "SYNTHETIC_PRIVATE_NAME.md").writeText("private")
        val module = DocumentsModule(files) { it != "created/SYNTHETIC_PRIVATE_NAME.md" }
        val out = module.tools.first { it.definition.name == "open_document" }.execute(JSONObject())
        assertTrue(out.contains("ordinary.md"))
        assertFalse(out.contains("SYNTHETIC_PRIVATE_NAME"))
    }
}
