package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.tools.formats.OfficeFormatAdapter
import org.json.JSONArray
import org.json.JSONObject
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.StringReader
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A changed copy of a file he attached (his template, his contract, his table): only the asked words or cells
 * differ, and that is checked on the written copy, part by part. The file he attached is never written to.
 */
internal object FileWords {
    private val OFFICE = setOf(DocumentFormat.DOCX, DocumentFormat.PPTX, DocumentFormat.XLSX)
    private val TEXT_PARTS = Regex("word/(?:document|header\\d*|footer\\d*|footnotes|endnotes)\\.xml|" +
        "ppt/slides/slide\\d+\\.xml|xl/sharedStrings\\.xml|xl/worksheets/[^/]+\\.xml")
    private const val SHOWN = 40_000

    /** The words of the file, one entry for each paragraph or cell, for choosing what to change. */
    fun shown(file: File, format: DocumentFormat): JSONArray {
        val lines = when (format) {
            in OFFICE -> {
                val parts = texts(read(file))
                if (format == DocumentFormat.XLSX) WorkbookCells(parts.toMutableMap()).let { book ->
                    book.sheets.keys.flatMap { name -> listOf("[$name]") + book.shown(name) }
                } else parts.filterKeys(TEXT_PARTS::matches).toSortedMap(compareBy<String> { it.length }.thenBy { it })
                    .values.flatMap(OfficeWords::paragraphs)
            }
            else -> file.readText().lines()
        }
        var room = SHOWN
        return JSONArray(lines.filter { it.isNotBlank() }.takeWhile { room -= it.length; room > 0 })
    }

    fun write(file: File, format: DocumentFormat, changes: List<DocumentChange>, to: File): List<String> {
        require(format != DocumentFormat.PDF) {
            "ملف PDF مرفق لا تُغيَّر كلماته في مكانها: اقرأه وأنشئ منه مستندًا جديدًا"
        }
        val allowed = setOf(DocumentChange.REPLACE_TEXT) +
            if (format == DocumentFormat.XLSX) setOf(DocumentChange.SET_CELL) else emptySet()
        require(changes.all { it.op in allowed }) { "في ملف مرفق المتاح: " + allowed.joinToString("، ") }
        return if (format in OFFICE) office(file, changes, to) else plain(file, format, changes, to)
    }

    private fun plain(file: File, format: DocumentFormat, changes: List<DocumentChange>, to: File): List<String> {
        val text = changes.fold(DocumentContentVerifier.utf8(file.readBytes())) { text, change ->
            DocumentChange.requireFound(change, DocumentEdit.occurrences(text, change.find))
            text.replace(change.find, change.with)
        }
        if (format == DocumentFormat.JSON) org.json.JSONTokener(text).nextValue()
        to.writeText(text)
        require(to.readText() == text) { "النص المكتوب لا يطابق الطلب" }
        return listOf("UTF-8 text read back")
    }

    private fun office(file: File, changes: List<DocumentChange>, to: File): List<String> {
        val original = read(file)
        val parts = texts(original).toMutableMap()
        val (words, cells) = changes.partition { it.op == DocumentChange.REPLACE_TEXT }
        words.forEach { change ->
            val places = parts.keys.filter(TEXT_PARTS::matches)
            DocumentChange.requireFound(change, places.sumOf { OfficeWords.count(parts.getValue(it), change.find) })
            places.forEach { parts[it] = OfficeWords.replace(parts.getValue(it), change.find, change.with) }
        }
        if (cells.isNotEmpty()) WorkbookCells(parts).let { book -> cells.forEach(book::set) }
        val before = texts(original)
        val written = original.keys.filter { it !in before || it in parts }.associateWith { name ->
            parts[name]?.takeIf { it != before[name] }?.toByteArray(Charsets.UTF_8) ?: original.getValue(name)
        }
        ZipOutputStream(to.outputStream().buffered()).use { zip ->
            written.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
        }
        return verified(before, written, words, cells, to)
    }

    private fun verified(before: Map<String, String>, written: Map<String, ByteArray>, words: List<DocumentChange>,
                         cells: List<DocumentChange>, to: File): List<String> {
        val again = read(to)
        require(again.keys == written.keys && again.all { (name, bytes) -> bytes.contentEquals(written[name]) }) {
            "الملف المكتوب لا يطابق الطلب"
        }
        val now = texts(again)
        val changed = now.filter { (name, text) -> before[name] != text }
        changed.forEach { (name, text) ->
            wellFormed(text)
            if (cells.isEmpty()) require(OfficeWords.paragraphs(text) == OfficeWords.paragraphs(before.getValue(name))
                .map { words.fold(it) { line, change -> line.replace(change.find, change.with) } }) {
                "الملف المكتوب لا يطابق الطلب: $name"
            }
        }
        return listOf("Office ZIP reopened", "${changed.size} parts changed, ${again.size - changed.size} identical")
    }

    private fun wellFormed(xml: String) {
        require("<!DOCTYPE" !in xml) { "جزء Office يحتوي تعريفًا خارجيًا" }
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        parser.setErrorHandler(object : DefaultHandler() {
            override fun fatalError(e: SAXParseException) { throw e }
        })
        try { parser.parse(InputSource(StringReader(xml))) } catch (e: SAXException) {
            throw IllegalStateException("الملف المعدّل غير سليم", e)
        }
    }

    private fun texts(parts: Map<String, ByteArray>): Map<String, String> =
        parts.filterKeys { it.endsWith(".xml") || it.endsWith(".rels") }
            .mapNotNull { (name, bytes) ->
                runCatching { DocumentContentVerifier.utf8(bytes) }.getOrNull()?.let { name to it }
            }.toMap()

    private fun read(file: File): Map<String, ByteArray> {
        val zip = runCatching { ZipFile(file) }.getOrNull()
        requireNotNull(zip) { "هذا الملف محمي بكلمة سر أو تالف" }
        return zip.use {
            var room = OfficeFormatAdapter.TOTAL_LIMIT
            it.entries().asSequence().filter { entry -> !entry.isDirectory }.associateTo(LinkedHashMap()) { entry ->
                val bytes = it.getInputStream(entry).use { input -> OfficeFormatAdapter.readCapped(input, room) }
                room -= bytes.size
                entry.name to bytes
            }
        }
    }
}
