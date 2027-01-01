package org.ecangi.agent.cleanv2.components

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.FilePage
import org.ecangi.agent.cleanv2.ViewProblem
import org.ecangi.agent.cleanv2.WordBlock
import org.ecangi.agent.cleanv2.openForViewing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FileViewerTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun aTextFileOpensAndABrokenOneSaysSo() = runBlocking {
        val good = File(folder.root, "a.txt").apply { writeText("مرحبا\nبالعالم") }
        val opened = openForViewing(good)
        assertFalse(opened.failed)
        assertEquals("مرحبا\nبالعالم", opened.pages?.text(0))
        assertEquals(false, opened.pages?.drawn)
        val bad = File(folder.root, "b.docx").apply { writeText("not a zip") }
        assertTrue(openForViewing(bad).failed)
    }

    private fun zip(name: String, vararg parts: Pair<String, String>) = File(folder.root, name).apply {
        ZipOutputStream(outputStream()).use { out ->
            parts.forEach { (part, text) -> out.putNextEntry(ZipEntry(part)); out.write(text.toByteArray());
                out.closeEntry() }
        }
    }

    @Test fun theReasonAFileDoesNotOpenIsExact() = runBlocking {
        assertEquals(ViewProblem.GONE, openForViewing(File(folder.root, "gone.pdf")).problem)
        assertEquals(ViewProblem.EMPTY, openForViewing(File(folder.root, "e.txt").apply { createNewFile() }).problem)
        assertEquals(ViewProblem.UNSUPPORTED, openForViewing(File(folder.root, "s.mp3").apply {
            writeText("x") }).problem)
        assertEquals(ViewProblem.DAMAGED, openForViewing(File(folder.root, "d.xlsx").apply { writeText("x") }).problem)
    }

    @Test fun aWorkbookOpensAsTablesAndAWordFileWithItsHeadings() = runBlocking {
        val row = { a: String, b: String ->
            "<row><c r=\"A1\" t=\"inlineStr\"><is><t>$a</t></is></c><c r=\"C1\" t=\"inlineStr\"><is><t>$b</t></is></c></row>" }
        val book = openForViewing(
            zip("b.xlsx", "xl/worksheets/sheet1.xml" to "<sheetData>${row("قلم", "دفتر")}</sheetData>",
            "xl/worksheets/sheet2.xml" to "<sheetData>${row("a", "b")}</sheetData>")).pages!!
        assertEquals(2, book.count)
        assertEquals(listOf(listOf("قلم", "", "دفتر")), (book.page(0) as FilePage.Grid).rows)
        assertEquals(listOf(0), book.find("دفتر"))
        val word = openForViewing(zip("w.docx", "word/document.xml" to
            "<w:p><w:pPr><w:pStyle w:val=\"Heading2\"/></w:pPr><w:r><w:t>عنوان</w:t></w:r></w:p>")).pages!!
        assertEquals(FilePage.Document(listOf(WordBlock.Heading(2, "عنوان"))), word.page(0))
    }

    @Test fun aCsvIsATableAndMarkdownIsDrawnAsMarkdown() = runBlocking {
        val sheet = openForViewing(File(folder.root, "a.csv").apply {
            writeText("a;b\n1;2") }).pages!!.page(0) as FilePage.Grid
        assertEquals(listOf(listOf("a", "b"), listOf("1", "2")), sheet.rows)
        assertTrue(openForViewing(File(folder.root, "a.md").apply {
            writeText("# x") }).pages!!.page(0) is FilePage.Markdown)
        val long = openForViewing(File(folder.root, "l.csv").apply {
            writeText((1..2500).joinToString("\n") { "$it,x" }) })
        assertEquals(true, (long.pages!!.page(0) as FilePage.Grid).run {
            rows.size == 2500 && rows.last() == listOf("2500", "x") })
    }
}
