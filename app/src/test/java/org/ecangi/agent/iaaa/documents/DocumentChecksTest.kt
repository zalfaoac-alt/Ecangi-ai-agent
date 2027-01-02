package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseBlocks
import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseTable
import org.junit.Assert.assertThrows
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
        assertThrows(IllegalArgumentException::class.java) {
            DocumentChecks.verify(parseBlocks("docx"), file, null) { 0 } }
        file.writeText("%PDF-1.7")
        assertThrows(IllegalArgumentException::class.java) { DocumentChecks.verify(parseBlocks("pdf"), file, 2) { 1 } }
        file.writeText("Not PDF")
        assertThrows(IllegalArgumentException::class.java) { DocumentChecks.verify(parseBlocks("pdf"), file, 2) { 2 } }
    }
}
