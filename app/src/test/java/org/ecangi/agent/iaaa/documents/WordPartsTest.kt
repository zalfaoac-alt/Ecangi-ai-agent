package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** With the property "samples" set, the files are also kept for looking at them in a real office program. */
class WordPartsTest {
    @get:Rule val folder = TemporaryFolder()

    private val blocks = """{"page":{"size":"A4","orientation":"portrait"},"blocks":[
        {"type":"heading","level":1,"text":"ملخّص المبيعات"},{"type":"paragraph","text":"ارتفعت المبيعات 12% في Q3 إلى ${'$'}75.20."},
        {"type":"bullets","items":["بند أول","Second item"]},
        {"type":"table","header":["الشهر","المبلغ"],"rows":[["كانون",120],["شباط",180]]},
        {"type":"table","header":["Month","Amount"],"rows":[["January",120]]},
        {"type":"heading","level":2,"text":"الرسم"},
        {"type":"chart","kind":"bar","title":"المبيعات","labels":["كانون","شباط"],
         "series":[{"name":"2025","values":[120,180]},{"name":"2026","values":[150,-20]}],"unit":"دولار","source":"المصدر: الفواتير"},
        {"type":"chart","kind":"pie","title":"Costs","labels":["Rent","Food"],"values":[3,1]}]}"""

    private fun request(format: String, content: String = blocks) = DocumentRequest.parse(
        JSONObject().put("format", format).put("title", "تقرير المبيعات").put("content", JSONObject(content)))

    @Test fun everyOfficeFormatHoldsTheChartsAndIsVerifiedAgain() {
        listOf("docx", "pptx").forEach { format ->
            val file = folder.newFile("sample.$format")
            OoxmlDocuments.write(request(format), file)
            assertEquals(2, DocumentChecks.verify(request(format), file, null) { 0 }.size)
            System.getenv("EAGLE_SAMPLES")?.let { file.copyTo(java.io.File(it, file.name), true) }
        }
        val sheet = DocumentRequestTest.parseTable("xlsx", """{"page":{"size":"A4","orientation":"landscape"},"header":["الشهر","البيع","النسبة"],
            "rows":[["كانون",120,{"formula":"=B2/300","percent":true}],["شباط",180,{"formula":"=B3/300","percent":true}]],
            "chart":{"type":"line","title":"البيع","values":["B"],"unit":"دولار"}}""")
        val file = folder.newFile("sample.xlsx")
        OoxmlDocuments.write(sheet, file)
        assertEquals(2, DocumentChecks.verify(sheet, file, null) { 0 }.size)
        System.getenv("EAGLE_SAMPLES")?.let { file.copyTo(java.io.File(it, file.name), true) }
    }

    @Test fun headingsBulletsAndTablesAreWordsOwnAndArabicStartsAtTheRight() {
        val xml = WordParts.of(request("docx")).getValue("word/document.xml")
        assertTrue("<w:pStyle w:val=\"Heading1\"/><w:bidi/>" in xml)
        assertTrue("\u200E${'$'}75.20\u200E" in xml)
        assertEquals(2, Regex("<w:numPr>").findAll(xml).count())
        assertEquals(1, Regex("<w:bidiVisual/>").findAll(xml).count())
        assertFalse("In Word, right means the end of an Arabic line", "w:jc" in xml)
        val turned = WordParts.of(request("docx", """{"page":{"size":"Letter","orientation":"landscape"},"blocks":[{"type":"paragraph","text":"x"}]}"""))
        assertTrue("<w:pgSz w:w=\"15840\" w:h=\"12240\" w:orient=\"landscape\"/>" in turned.getValue(
            "word/document.xml"))
    }

    @Test fun aTextFileKeepsTheNumbersOfAChartAsATable() {
        val text = TextDocuments.content(request("md"))
        assertTrue(text, "| شباط | 180 | -20 |" in text && "الفواتير" in text)
        assertTrue("<td dir=\"auto\">-20</td>" in TextDocuments.content(request("html")))
        assertTrue("شباط: 2025 180, 2026 -20" in DocumentPreview.text(
            JSONObject().put("format", "docx").put("title", "t")
            .put("content", JSONObject(blocks))))
    }
}
