package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseBlocks
import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseTable
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentChecksTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun malformedCsvAndIncorrectCountsFailVerification() {
        assertThrows(IllegalArgumentException::class.java) { DocumentChecks.csvRows("\"unfinished") }
        assertThrows(IllegalArgumentException::class.java) { DocumentChecks.csvRows("\"quoted\"junk") }
        val file = tmp.newFile().apply { writeText("Name,Count\r\n") }
        assertThrows(IllegalArgumentException::class.java) {
            DocumentChecks.verify(parseTable("csv"), file, null) { 0 }
        }
    }

    @Test fun brokenXmlMissingEntriesAndPdfPageMismatchesAreFailures() {
        val file = tmp.newFile()
        ZipOutputStream(file.outputStream()).use {
            it.putNextEntry(ZipEntry("[Content_Types].xml"))
            it.write("<Types".toByteArray())
        }
        assertThrows(Exception::class.java) { DocumentChecks.verify(parseBlocks("docx"), file, null) { 0 } }
        ZipOutputStream(file.outputStream()).use {
            it.putNextEntry(ZipEntry("[Content_Types].xml"))
            it.write("<Types/>".toByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) { DocumentChecks.verify(parseBlocks("docx"), file, null) { 0 } }
        file.writeText("%PDF-1.7")
        assertThrows(IllegalArgumentException::class.java) { DocumentChecks.verify(parseBlocks("pdf"), file, 2) { 1 } }
        file.writeText("Not PDF")
        assertThrows(IllegalArgumentException::class.java) { DocumentChecks.verify(parseBlocks("pdf"), file, 2) { 2 } }
    }
    @Test fun aWellFormedDocumentWithChangedValuesFailsContentVerification() {
        val csv = tmp.newFile()
        val csvRequest = parseTable("csv")
        csv.writeText(TextDocuments.content(csvRequest).replaceFirst(Regex("""[^,\r\n]+"""), "Different"))
        assertThrows(IllegalArgumentException::class.java) { DocumentChecks.verify(csvRequest, csv, null) { 0 } }
        val jsonRequest = parseBlocks("json")
        val json = tmp.newFile().apply { writeText(org.json.JSONObject(TextDocuments.content(jsonRequest))
            .put("content", org.json.JSONObject("""{"blocks":[{"type":"paragraph","text":"different"}]}""")).toString()) }
        assertThrows(IllegalArgumentException::class.java) { DocumentChecks.verify(jsonRequest, json, null) { 0 } }
        for ((format, part) in listOf("docx" to "word/document.xml", "xlsx" to "xl/worksheets/sheet1.xml")) {
            val request = if (format == "docx") parseBlocks(format) else parseTable(format)
            val original = tmp.newFile()
            OoxmlDocuments.write(request, original)
            assertTrue(DocumentChecks.verify(request, original, null) { 0 }.contentVerified)
            val altered = tmp.newFile()
            java.util.zip.ZipFile(original).use { zip ->
                ZipOutputStream(altered.outputStream()).use { out ->
                    zip.entries().asSequence().forEach { entry ->
                        out.putNextEntry(ZipEntry(entry.name))
                        var body = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                        if (entry.name == part) body = if (format == "docx")
                            body.replaceFirst(Regex(""">[^<]+</w:t>"""), ">Tampered</w:t>")
                        else body.replaceFirst("""r="B2"""", """r="C2"""")
                        out.write(body.toByteArray())
                        out.closeEntry()
                    }
                }
            }
            assertThrows(format, IllegalArgumentException::class.java) { DocumentChecks.verify(request, altered, null) { 0 } }
        }
    }

    @Test fun pdfPageCountDoesNotProveTheActualText() {
        val request = parseBlocks("pdf")
        val file = tmp.newFile().apply { writeText("%PDF-1.7") }
        val structuralOnly = DocumentChecks.verify(request, file, 1) { 1 }
        assertFalse(structuralOnly.contentVerified)
        assertTrue(structuralOnly.structural.isNotEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            DocumentChecks.verify(request, file, 1, pdfText = { listOf("wrong text") }) { 1 }
        }
        val latin = DocumentRequest.parse(org.json.JSONObject("""{"format":"pdf","title":"Title","content":
            {"blocks":[{"type":"paragraph","text":"Exact PDF evidence"}]}}"""))
        assertTrue(DocumentChecks.verify(latin, file, 1, pdfText = { listOf("Title\nExact PDF evidence") }) { 1 }.contentVerified)
    }
    @Test fun pdfReadBackAcceptsLayoutWrapAndRtlVisualOrderButRejectsChangedWords() {
        val intended = "identifier-AB12CD34\nمرحبا بالعالم\nLatin text"
        assertTrue(DocumentChecks.pdfContentMatches(intended, "identifier-AB12\nCD34\nبالعالم مرحبا\nLatin text"))
        assertFalse(DocumentChecks.pdfContentMatches(intended, "identifier-AB12\nCD34\nمرحبا بالعالم\nLatin text"))
        assertFalse(DocumentChecks.pdfContentMatches(intended, "identifier-AB12\nCD34\nبالكون مرحبا\nLatin text"))
        assertFalse(DocumentChecks.pdfContentMatches(intended, "identifier-AB12\nCD34\nبالعالم مرحبا\nL atin text"))
    }

    @Test fun pdfRejectsSemanticSubstitutionsWithoutBreakingArabicPresentationForms() {
        assertFalse(DocumentChecks.pdfContentMatches("Area: 12 m²", "Area: 12 m2"))
        assertFalse(DocumentChecks.pdfContentMatches("Dose: 1 µg", "Dose: 1 μg"))
        assertTrue(DocumentChecks.pdfContentMatches("لا", "ﻻ"))
        assertTrue(DocumentChecks.pdfContentMatches("Area: 12 m²", "Area: 12 m²"))
    }
}
