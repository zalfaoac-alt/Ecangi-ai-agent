package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Element
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

/** Independent DOM oracle over actual package contents, with expectations taken from request literals. */
class OfficeContentVerifierTest {
    @get:Rule val tmp = TemporaryFolder()
    private val word = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private val sheet = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private val wordPart = "word/document.xml"
    private val sheetPart = "xl/worksheets/sheet1.xml"
    private fun request(format: String, content: String) = DocumentRequest.parse(
        JSONObject().put("format", format).put("title", "Independent inventory").put("content", JSONObject(content)))
    private fun doc() = request("docx", """{"blocks":[{"type":"heading","text":"Stock & control","level":3},{"type":"paragraph","text":"Verified batch 17"},{"type":"table","header":["Item","Qty"],"rows":[["مخزون",29]]}]}""")
    private fun book() = request("xlsx", """{"header":["Qty","Active","Label"],"rows":[[17,true,"مخزون"],[29,false,"=2+2"]]}""")
    private fun verify(r: DocumentRequest, f: File) = DocumentChecks.verify(r, f, null) { error("Not PDF") }
    private fun accepted(r: DocumentRequest, f: File) { assertEquals(2, verify(r, f).size) }
    private fun rejected(r: DocumentRequest, f: File) {
        assertThrows(IllegalArgumentException::class.java) { verify(r, f) } }
    private fun fixture(r: DocumentRequest, part: String, edit: (String) -> String): File {
        val initial = tmp.newFile()
        OoxmlDocuments.write(r, initial)
        val result = tmp.newFile()
        var changed = false
        ZipFile(initial).use { zip ->
            ZipOutputStream(result.outputStream()).use { out ->
                zip.entries().asSequence().forEach { e ->
                    val bytes = zip.getInputStream(e).use { it.readBytes() }
                    out.putNextEntry(ZipEntry(e.name))
                    if (e.name == part) {
                        val before = bytes.toString(Charsets.UTF_8)
                        val after = edit(before)
                        assertNotEquals(before, after)
                        changed = true
                        out.write(after.toByteArray(Charsets.UTF_8))
                    } else out.write(bytes)
                    out.closeEntry()
                }
            }
        }
        assertTrue(changed)
        return result
    }
    private fun root(f: File, part: String): Element = ZipFile(f).use { zip ->
        zip.getInputStream(zip.getEntry(part)).use { input ->
            DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true }.newDocumentBuilder().parse(input).documentElement
        }
    }
    private fun elements(e: Element, ns: String, name: String): List<Element> {
        val list = e.getElementsByTagNameNS(ns, name)
        return (0 until list.length).map { list.item(it) as Element }
    }
    private fun texts(e: Element) = elements(e, word, "t").map { it.textContent }
    private fun cell(e: Element, address: String) = elements(e, sheet, "c").single { it.getAttribute("r") == address }
    private fun value(e: Element, address: String) = elements(cell(e, address), sheet, "v").single().textContent

    @Test fun wordEquivalentEntityEncodingPreservesHeadingsParagraphsAndTable() {
        val r = doc()
        val f = fixture(r, wordPart) { it.replace("Stock &amp; control", "Stock &#38; control") }
        val actual = root(f, wordPart)
        assertEquals(listOf(r.title, "Stock & control", "Verified batch 17", "Item", "Qty", "مخزون", "29"),
            texts(actual))
        val heading = elements(actual, word, "p")[1]
        assertEquals("30", elements(heading, word, "sz").single().getAttributeNS(word, "val"))
        assertEquals(2, elements(actual, word, "tr").size)
        assertEquals(4, elements(actual, word, "tc").size)
        accepted(r, f)
    }

    @Test fun wordMissingParagraphWithCorrectTitleIsRejected() {
        val r = doc()
        val f = fixture(r, wordPart) {
            it.replace("<w:p><w:r><w:t xml:space=\"preserve\">Verified batch 17</w:t></w:r></w:p>", "") }
        val actual = root(f, wordPart)
        assertEquals(r.title, texts(actual).first())
        assertFalse("Verified batch 17" in texts(actual))
        rejected(r, f)
    }

    @Test fun wordChangedHeadingOrTableValueIsRejected() {
        val r = doc()
        rejected(r, fixture(r, wordPart) { it.replace("w:val=\"30\"", "w:val=\"28\"") })
        val f = fixture(r, wordPart) { it.replace(">29</w:t>", ">92</w:t>") }
        assertTrue("92" in texts(root(f, wordPart)))
        rejected(r, f)
    }

    @Test fun sheetEquivalentNumericEncodingPreservesAddressesTypesAndValues() {
        val r = book()
        val f = fixture(r, sheetPart) { it.replace("<v>17</v>", "<v>17.0</v>") }
        val actual = root(f, sheetPart)
        assertEquals(0, value(actual, "A2").toBigDecimal().compareTo(r.table!!.rows[0][0].toString().toBigDecimal()))
        assertEquals("b", cell(actual, "B2").getAttribute("t"))
        assertEquals("1", value(actual, "B2"))
        assertEquals("مخزون", elements(cell(actual, "C2"), sheet, "t").single().textContent)
        assertEquals("=2+2", elements(cell(actual, "C3"), sheet, "t").single().textContent)
        assertEquals(9, elements(actual, sheet, "c").size)
        accepted(r, f)
    }

    @Test fun sheetWrongCellValueWithCorrectAddressesIsRejected() {
        val r = book()
        val f = fixture(r, sheetPart) { it.replace("<v>17</v>", "<v>71</v>") }
        val actual = root(f, sheetPart)
        assertEquals("71", value(actual, "A2"))
        assertEquals(9, elements(actual, sheet, "c").size)
        rejected(r, f)
    }

    @Test fun sheetWrongAddressTypeOrFormulaIsRejected() {
        val r = book()
        rejected(r, fixture(r, sheetPart) { it.replace("r=\"A2\"", "r=\"Z2\"") })
        rejected(r, fixture(r, sheetPart) { it.replace("<c r=\"B2\" t=\"b\">", "<c r=\"B2\">") })
        rejected(r, fixture(r, sheetPart) { it.replace("<v>17</v>", "<f>8+9</f><v>17</v>") })
    }
}
