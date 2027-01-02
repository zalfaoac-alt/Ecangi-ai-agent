package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseBlocks
import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** A valid Office package must not be accepted when its authored contents differ. */
class C6OoxmlIntegrityTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun altered(request: DocumentRequest, target: String, edit: (String) -> String): File {
        val original = tmp.newFile()
        val result = tmp.newFile()
        OoxmlDocuments.write(request, original)
        var changed = false
        ZipFile(original).use { zip ->
            ZipOutputStream(result.outputStream()).use { out ->
                for (entry in zip.entries().asSequence()) {
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    out.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == target) {
                        val before = bytes.toString(Charsets.UTF_8)
                        val after = edit(before)
                        assertNotEquals("The fixture must change the intended XML", before, after)
                        changed = true
                        out.write(after.toByteArray(Charsets.UTF_8))
                    } else out.write(bytes)
                    out.closeEntry()
                }
            }
        }
        assertTrue("The target part must exist", changed)
        return result
    }

    @Test fun wordWithMissingParagraphButValidXmlIsRejected() {
        val request = parseBlocks("docx")
        val file = altered(request, "word/document.xml") { xml ->
            val paragraph = Regex("<w:p>.*?</w:p>").findAll(xml)
                .single { it.value.contains("Second line") }.value
            xml.replace(paragraph, "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DocumentChecks.verify(request, file, null) { error("Not PDF") }
        }
    }

    @Test fun excelWithIncorrectQuantityButValidXmlIsRejected() {
        val request = parseTable("xlsx")
        val file = altered(request, "xl/worksheets/sheet1.xml") {
            it.replace("<c r=\"B2\"><v>2</v></c>", "<c r=\"B2\"><v>20</v></c>")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DocumentChecks.verify(request, file, null) { error("Not PDF") }
        }
    }

    @Test fun genuineWordAndExcelRetainArabicAndLiteralFormulaText() {
        for (request in listOf(parseBlocks("docx"), parseTable("xlsx"))) {
            val file = tmp.newFile()
            OoxmlDocuments.write(request, file)
            assertEquals(2, DocumentChecks.verify(request, file, null) { error("Not PDF") }.size)
        }
    }
}
