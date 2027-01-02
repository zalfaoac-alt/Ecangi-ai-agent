package org.ecangi.agent.iaaa.live

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveToolReceiptsTest {
    private fun parsed(tool: LiveTool, output: JSONObject, target: LiveReceiptTarget? = null) =
        LiveToolReceipts.classify(tool, true, target, true, output.toString())

    @Test fun indexedSourceNeverClaimsDirectFetchAndOnlyProjectsTheHost() {
        val journal = LiveExecutionJournal("research")
        val receipt = JSONObject().put("success", true).put("httpCode", 200).put("truncated", false)
            .put("verification", "PUBLIC_PAGE_UNTRUSTED").put("text", "private excerpt")
            .put("sourceId", "b0046bd1-5c15-42ce-a0c7-7abf8fa0a560")
            .put("extractor", "exa").put("url", "https://data.example.org/path?password=hidden")
        journal.indexedWebExtract("indexed", receipt.toString())
        val evidence = journal.events.value.single().evidence!!
        assertEquals(LivePhase.OBSERVED, journal.events.value.single().phase)
        assertEquals(listOf(LivePhase.OBSERVED), journal.recentTransitions().map { it.phase })
        assertEquals("data.example.org", evidence.webHost)
        assertTrue(evidence.webViaIndex)
        assertNull(evidence.httpStatus)
        assertFalse(evidence.toString().contains("hidden"))
        assertFalse(evidence.toString().contains("private excerpt"))

        listOf("https://foo@example.org/report", "https://192.168.1.4/report", "https://host.internal/report")
            .forEachIndexed { index, url ->
                journal.indexedWebExtract("invalid-host-$index", receipt.put("url", url).toString())
                assertNull(journal.events.value.last().evidence?.webHost)
            }
    }

    @Test fun textSaveNeedsAnActualBooleanReadBackAndPositiveBytes() {
        val receipt = JSONObject().put("filename", "report.txt").put("saved", true).put("readBack", true).put("bytes",
            9)
        val target = LiveReceiptTarget(name = "report.txt")
        assertEquals(LivePhase.VERIFIED, parsed(LiveTool.SAVE_FILE, receipt, target).phase)
        assertEquals("report.txt", parsed(LiveTool.SAVE_FILE, receipt, target).evidence?.displayName)
        for (mutated in listOf(
            JSONObject(receipt.toString()).put("readBack", "true"),
            JSONObject(receipt.toString()).put("saved", "true"),
            JSONObject(receipt.toString()).put("bytes", 1.5),
            JSONObject(receipt.toString()).put("bytes", 0),
            JSONObject(receipt.toString()).put("filename", "other.txt"),
            JSONObject(receipt.toString()).put("filename", "/private/report.txt")
        )) {
            assertEquals(mutated.toString(), LivePhase.UNVERIFIED, parsed(LiveTool.SAVE_FILE, mutated, target).phase)
        }
    }

    @Test fun structuralPdfOrOfficeReceiptNeverClaimsFullVerification() {
        val oldPdf = JSONObject().put("filename", "report.pdf").put("saved", true).put("readBack", true).put("bytes",
            128)
        val old = parsed(LiveTool.SAVE_FILE, oldPdf, LiveReceiptTarget(name = "report.pdf"))
        assertEquals(LivePhase.OBSERVED, old.phase)
        assertEquals(LiveEvidenceKind.PDF_STRUCTURE, old.evidence?.kind)
        val create = JSONObject().put("file", "created/report.pdf").put("saved", true).put("verified",
            true).put("bytes", 128)
            .put("checks", JSONArray(listOf("PDF header", "PDF: 2 pages")))
        val pdf = parsed(LiveTool.CREATE_DOCUMENT, create, LiveReceiptTarget(format = "pdf"))
        assertEquals(LivePhase.OBSERVED, pdf.phase)
        assertEquals(LiveEvidenceKind.PDF_STRUCTURE, pdf.evidence?.kind)
        assertEquals("report.pdf", pdf.evidence?.displayName)
        val office = create.put("file", "created/report.xlsx")
            .put("checks", JSONArray(listOf("Office ZIP opened", "Office: 4 XML parts parsed")))
        assertEquals(LivePhase.OBSERVED, parsed(LiveTool.CREATE_DOCUMENT, office,
            LiveReceiptTarget(format = "xlsx")).phase)
        assertEquals(LivePhase.UNVERIFIED, parsed(LiveTool.CREATE_DOCUMENT, office,
            LiveReceiptTarget(format = "md")).phase)
        // The exact words the writer returns today, for Word, Excel and PowerPoint.
        mapOf("docx" to "Office: 3 XML parts independently verified",
            "xlsx" to "Office: 6 XML parts independently verified",
            "pptx" to "PowerPoint: 12 slides independently verified").forEach { (format, words) ->
            val made = create.put("file", "created/report.$format")
                .put("checks", JSONArray(listOf("Office ZIP opened", words)))
            val seen = parsed(LiveTool.CREATE_DOCUMENT, made, LiveReceiptTarget(format = format))
            assertEquals(format, LivePhase.OBSERVED, seen.phase)
        }
    }

    @Test fun writtenResultWithoutAuthorizedTargetNeverBecomesVerified() {
        val output = JSONObject().put("filename", "report.txt").put("saved", true).put("readBack", true).put("bytes", 9)
        assertEquals(LivePhase.UNVERIFIED, parsed(LiveTool.SAVE_FILE, output).phase)
        val created = JSONObject().put("file", "created/report.md").put("saved", true).put("verified", true)
            .put("bytes", 9).put("checks", JSONArray(listOf("UTF-8 text read back")))
        assertEquals(LivePhase.UNVERIFIED, parsed(LiveTool.CREATE_DOCUMENT, created).phase)
        assertEquals(LivePhase.VERIFIED, parsed(LiveTool.CREATE_DOCUMENT, created,
            LiveReceiptTarget(format = "md")).phase)
    }

    @Test fun metadataCannotPackAPathOrUntrustedErrorIntoProjection() {
        val malicious = "secret@example.test/contacts"
        val rejected = JSONObject().put("status", "error").put("reason", malicious)
        val decision = parsed(LiveTool.READ_DOCUMENT, rejected)
        assertEquals(LiveReason.TOOL_ERROR, decision.reason)
        assertFalse(decision.toString().contains(malicious))
        assertNull(LiveToolReceipts.target(LiveTool.SAVE_FILE, JSONObject().put("filename", "../private.txt")))
        assertNull(LiveToolReceipts.target(LiveTool.SAVE_FILE, JSONObject().put("filename", "test\u202Etxt")))
        assertEquals("report.txt", LiveToolReceipts.target(LiveTool.READ_DOCUMENT,
            JSONObject().put("filename", "created/report.txt"))?.name)
    }

    @Test fun genuineWebReceiptIsObservedButNeverVerifiesFactsAndDoesNotKeepAUrl() {
        val receipt = JSONObject().put("url", "https://example.test/?secret=owner-private")
            .put("success", true).put("httpCode", 200).put("truncated", true)
            .put("verification", "PUBLIC_PAGE_UNTRUSTED").put("text", "private excerpt")
            .put("sourceId", "e8197688-86eb-490f-963e-1164516fa4c0")
        val decision = parsed(LiveTool.READ_WEB_PAGE, receipt)
        assertEquals(LivePhase.OBSERVED, decision.phase)
        assertEquals(LiveEvidence(LiveEvidenceKind.WEB_PARTIAL, textCharacters = 15, httpStatus = 200,
            webHost = "example.test"),
            decision.evidence)
        assertFalse(decision.toString().contains("https://"))
        assertFalse(decision.toString().contains("owner-private"))
        assertFalse(decision.toString().contains("private excerpt"))
        assertEquals(LivePhase.UNVERIFIED, parsed(LiveTool.READ_WEB_PAGE,
            receipt.put("sourceId", JSONObject.NULL)).phase)
        assertEquals(LiveReason.WEB_ACCESS_DENIED, parsed(LiveTool.READ_WEB_PAGE,
            receipt.put("success", false).put("httpCode", 403)).reason)
        assertEquals(LiveReason.WEB_TIMEOUT, parsed(LiveTool.READ_WEB_PAGE, receipt.put("httpCode", 504)).reason)
    }

    @Test fun transportSuccessWithoutAToolStartOrAWellFormedReceiptCannotShowSuccess() {
        val good = """{"saved":true,"readBack":true,"filename":"report.txt","bytes":7}"""
        assertEquals(LivePhase.UNVERIFIED,
            LiveToolReceipts.classify(LiveTool.SAVE_FILE, false, null, true, good).phase)
        assertEquals(LivePhase.UNVERIFIED,
            LiveToolReceipts.classify(LiveTool.SAVE_FILE, true, null, true, good + " trailing").phase)
        assertEquals(LivePhase.UNVERIFIED,
            LiveToolReceipts.classify(LiveTool.SAVE_FILE, true, null, true, "x".repeat(5001)).phase)
    }
    @Test fun photosNeedDestinationReadBackOfTheIntendedBatchBeforeVerified() {
        val target = LiveToolReceipts.target(LiveTool.MOVE_PHOTOS,
            JSONObject().put("album", "Selected").put("ids", JSONArray(listOf(1, 2, 3))))
        val receipt = org.ecangi.agent.iaaa.photos.PhotoMoveReceipt.Batch(3, 1, 1, 1)
        val result = JSONObject(receipt.json("Selected", listOf(1, 2, 3)))
        assertEquals(LivePhase.OBSERVED, parsed(LiveTool.MOVE_PHOTOS, result, target).phase)
        assertEquals(1, parsed(LiveTool.MOVE_PHOTOS, result, target).evidence?.movedItems)
        val complete = result.put("moved", 2).put("unconfirmed", 0)
        assertEquals(LivePhase.VERIFIED, parsed(LiveTool.MOVE_PHOTOS, complete, target).phase)
        val different = JSONObject(org.ecangi.agent.iaaa.photos.PhotoMoveReceipt.Batch(3, 2, 1, 0).json("Selected",
            listOf(1, 2, 4)))
        assertEquals(LivePhase.UNVERIFIED, parsed(LiveTool.MOVE_PHOTOS, different, target).phase)
        assertEquals(LivePhase.UNVERIFIED, parsed(LiveTool.MOVE_PHOTOS, complete.put("album", "Other"), target).phase)
    }

    @Test fun savedArabicPdfReadReportsExtractedTextButNotContentVerification() {
        val name = "تقرير الشحنة.pdf"
        val target = LiveToolReceipts.target(LiveTool.READ_FILE, JSONObject().put("filename", name))
        val receipt = JSONObject().put("status", "ok").put("filename", name).put("format", "pdf")
            .put("size", 1234).put("content", "Page 1\nShipment report")
            .put("coverage", JSONObject().put("total_pages", 1)
                .put("text_pages", JSONArray().put(1)).put("ocr_pages", JSONArray())
                .put("unread_pages", JSONArray()).put("text_truncated", false))
        val result = parsed(LiveTool.READ_FILE, receipt, target)
        assertEquals(LivePhase.OBSERVED, result.phase)
        assertEquals(LiveEvidenceKind.DOCUMENT_EXTRACTED, result.evidence?.kind)
        assertEquals(name, result.evidence?.displayName)
        assertEquals(1234L, result.evidence?.bytes)
        assertFalse(result.evidence!!.contentVerified)
        assertEquals(LivePhase.UNVERIFIED, parsed(LiveTool.READ_FILE, receipt,
            LiveReceiptTarget(name = "other.pdf")).phase)
        assertEquals(LivePhase.UNVERIFIED, parsed(LiveTool.READ_FILE,
            JSONObject(receipt.toString()).put("content", ""), target).phase)
    }

    @Test fun aDocumentReadWithoutAClearGoodResultIsNotShownAsRead() {
        val good = JSONObject().put("status", "ok").put("filename", "report.txt").put("size", 20).put("text", "words")
        assertEquals(LivePhase.OBSERVED, parsed(LiveTool.READ_DOCUMENT, good).phase)
        listOf("partial", "").forEach {
            assertNotEquals(it, LivePhase.OBSERVED, parsed(LiveTool.READ_DOCUMENT, JSONObject(good.toString())
                .put("status", it)).phase) }
    }
}
