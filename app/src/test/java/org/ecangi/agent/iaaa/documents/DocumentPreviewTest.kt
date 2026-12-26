package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, 26 Dec 2026: a window full of brackets and quotation marks is not acceptable. */
class DocumentPreviewTest {
    private fun preview(raw: String) = DocumentPreview.text(JSONObject(raw))

    @Test fun aWorkbookReadsAsRowsWithResults() {
        assertEquals("المنتج  |  2024  |  2025  |  التغيّر\nالزيت  |  3200  |  2560  |  -20% (=(C2-B2)/B2)",
            preview("""{"format":"xlsx","title":"t","content":{"header":["المنتج","2024","2025","التغيّر"],
                "rows":[["الزيت",3200,2560,{"formula":"=(C2-B2)/B2","percent":true}]]}}"""))
        assertTrue(preview("""{"format":"xlsx","title":"t","content":{"sheets":[{"name":"One","rows":[[1]]},
            {"name":"Two","rows":[[2]]}]}}""").contains("Two\n2"))
    }

    @Test fun aTextDocumentShowsEveryPartWithoutCode() {
        val shown = preview("""{"format":"docx","title":"t","content":{"blocks":[{"type":"heading","text":"عنوان"},
            {"type":"paragraph","text":"نص"},{"type":"bullets","items":["أول","ثانٍ"]},
            {"type":"table","rows":[["أ","ب"]]}]}}""")
        assertEquals("\nعنوان\nنص\n• أول\n• ثانٍ\nأ  |  ب", shown)
    }

    @Test fun whatCannotBeReadIsStillShownWhole() {
        assertTrue(preview("""{"format":"xlsx","title":"t","content":{"odd":1}}""").contains("odd"))
        assertTrue(preview("""{"format":"json","title":"t","content":{"blocks":[{"type":"paragraph","text":"x"}]}}""").contains("\"x\""))
    }
}
