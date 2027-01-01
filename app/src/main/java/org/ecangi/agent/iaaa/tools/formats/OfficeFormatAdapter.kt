package org.ecangi.agent.iaaa.tools.formats

import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * Word (.docx), Excel (.xlsx) and PowerPoint (.pptx) files are zip folders of XML. Their text is read straight
 * from that XML (no library): paragraphs, table cells and slides in their real order (from the relationship
 * files); spreadsheets as rows "a | b | c". Parts are read with real byte limits (a file that claims to be small
 * but unpacks to gigabytes is refused), and scanning is linear, never regex backtracking over whole parts.
 */
class OfficeFormatAdapter : FileFormatAdapter {
    companion object {
        const val PART_LIMIT = 8L * 1024 * 1024
        const val TOTAL_LIMIT = 40L * 1024 * 1024
        const val TEXT_LIMIT = 200_000
        private val DOCX = Regex("<w:t(?:\\s[^>]*)?>([^<]*)</w:t>|</w:p>|<w:tab/>|<w:br[^>]*/>|</w:tc>")
        private val WORD_PART = Regex("word/document\\d*\\.xml")
        private val SLIDE = Regex("<a:t>([^<]*)</a:t>|</a:p>")
        private val T = Regex("<t(?:\\s[^>]*)?>([^<]*)</t>")
        private val COLUMN = Regex("\\sr=\"([A-Z]{1,3})\\d+\"")
        private val TYPE = Regex("\\st=\"([^\"]*)\"")
        private val STYLE = Regex("\\ss=\"(\\d+)\"")
        private const val MAX_COLUMNS = 1024
        private val V = Regex("<v>([^<]*)</v>")
        private val SHEET = Regex("<sheet\\s[^>]*?name=\"([^\"]*)\"[^>]*?r:id=\"([^\"]*)\"")
        private val SLIDE_ID = Regex("<p:sldId\\s[^>]*?r:id=\"([^\"]*)\"")
        private val REL = Regex("<Relationship\\s[^>]*>")
        /** Programs write the two in either order. */
        private val REL_ID = Regex("\\sId=\"([^\"]*)\"")
        private val REL_TARGET = Regex("\\sTarget=\"([^\"]*)\"")

        fun unescape(s: String): String = if ('&' !in s) s else ENTITY.replace(s) { m ->
            val name = m.groupValues[1]
            when {
                name[0] != '#' -> NAMED.getValue(name)
                else -> (if (name[1] == 'x') name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull())
                    ?.takeIf { Character.isValidCodePoint(it) && it > 0 }?.let { String(Character.toChars(it)) } ?: m.value
            }
        }

        private val ENTITY = Regex("&(lt|gt|quot|apos|amp|#[0-9]{1,7}|#x[0-9A-Fa-f]{1,6});")
        private val NAMED = mapOf("lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "amp" to "&")

        /** Linear scan: every piece between [open…] and [close], in order (no regex over the whole part). */
        fun pieces(xml: String, open: String, close: String): List<String> {
            val out = ArrayList<String>()
            var i = xml.indexOf(open)
            while (i >= 0) {
                val start = xml.indexOf('>', i)
                if (start < 0) break
                if (xml[start - 1] == '/') { out += ""; i = xml.indexOf(open, start); continue }
                val end = xml.indexOf(close, start)
                if (end < 0) break
                out += xml.substring(i, end)
                i = xml.indexOf(open, end + close.length)
            }
            return out
        }

        fun docxText(xml: String): String = buildString {
            DOCX.findAll(xml).forEach { m ->
                when {
                    m.value == "</w:p>" || m.value.startsWith("<w:br") -> append('\n')
                    m.value == "<w:tab/>" || m.value == "</w:tc>" -> append('\t')
                    else -> append(unescape(m.groupValues[1]))
                }
            }
        }.lines().joinToString("\n") { it.trimEnd() }.replace(Regex("\n{3,}"), "\n\n").trim()

        fun slideText(xml: String): String = buildString {
            SLIDE.findAll(xml).forEach { m -> if (m.value == "</a:p>") append('\n') else append(unescape(m.groupValues[1])) }
        }.trim()

        fun sharedStrings(xml: String): List<String> =
            pieces(xml, "<si>", "</si>").map { si -> T.findAll(si).joinToString("") { unescape(it.groupValues[1]) } }

        /** Each value stays in its own column: a cell Excel left out of the file is an empty place, not a shift. */
        fun sheetRows(xml: String, shared: List<String>, dates: SheetDates = SheetDates.NONE): List<String> =
            sheetCells(xml, shared, dates).map(::rowText)

        private fun rowText(row: List<String>): String = row.joinToString(" | ").trimEnd(' ', '|')

        fun sheetCells(xml: String, shared: List<String>, dates: SheetDates): List<List<String>> =
            pieces(xml, "<row", "</row>").map { row ->
                val line = ArrayList<String>()
                cells(row).forEach { (attrs, body) ->
                    val column = COLUMN.find(attrs)?.let { SheetDates.column(it.groupValues[1]) } ?: line.size
                    while (line.size < minOf(column, MAX_COLUMNS)) line += ""
                    line += value(attrs, body, shared, dates)
                }
                line.dropLastWhile { it.isBlank() }
            }.filter { it.isNotEmpty() }

        private fun value(attrs: String, body: String, shared: List<String>, dates: SheetDates): String {
            val v = V.find(body)?.groupValues?.get(1)
            return when (TYPE.find(attrs)?.groupValues?.get(1)) {
                "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                "inlineStr" -> T.findAll(body).joinToString("") { unescape(it.groupValues[1]) }
                "b" -> if (v == "1") "TRUE" else "FALSE"
                null, "n" -> v?.let { dates.shown(it, STYLE.find(attrs)?.groupValues?.get(1)?.toIntOrNull()) }.orEmpty()
                else -> v?.let(::unescape).orEmpty()
            }
        }

        /** (attributes, body) of each <c …> cell of one row, linear. */
        private fun cells(row: String): List<Pair<String, String>> {
            val out = ArrayList<Pair<String, String>>()
            var i = row.indexOf("<c")
            while (i >= 0) {
                val next = row.getOrNull(i + 2)
                if (next != ' ' && next != '>' && next != '/') { i = row.indexOf("<c", i + 2); continue }
                val tagEnd = row.indexOf('>', i)
                if (tagEnd < 0) break
                val attrs = row.substring(i + 2, tagEnd)
                if (attrs.endsWith("/")) { out += attrs to ""; i = row.indexOf("<c", tagEnd); continue }
                val end = row.indexOf("</c>", tagEnd)
                if (end < 0) break
                out += attrs to row.substring(tagEnd + 1, end)
                i = row.indexOf("<c", end + 4)
            }
            return out
        }

        /** Relationship id → part path, e.g. rId3 → xl/worksheets/sheet2.xml. */
        fun rels(xml: String, base: String): Map<String, String> = REL.findAll(xml).mapNotNull {
            val id = REL_ID.find(it.value)?.groupValues?.get(1)
            val target = REL_TARGET.find(it.value)?.groupValues?.get(1)
            if (id == null || target == null) null
            else id to (if (target.startsWith("/")) target.drop(1) else base + target)
        }.toMap()

        fun sheets(workbookXml: String): List<Pair<String, String>> =
            SHEET.findAll(workbookXml).map { unescape(it.groupValues[1]) to it.groupValues[2] }.toList()

        fun slideIds(presentationXml: String): List<String> = SLIDE_ID.findAll(presentationXml).map { it.groupValues[1] }.toList()

        /** Reads at most [limit] real bytes, whatever the zip claims; more is refused. */
        fun readCapped(input: InputStream, limit: Long): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                require(total <= limit) { "document part too large" }
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    override fun supports(file: File): Boolean = file.extension.lowercase() in setOf("docx", "xlsx", "pptx")

    /** One sheet: its name and its cells, each in its own column. */
    data class Sheet(val name: String, val rows: List<List<String>>)

    /** The parts of one Office file, read once with one limit for all of them. */
    private class Parts(private val zip: ZipFile) {
        private var budget = TOTAL_LIMIT
        fun read(name: String): String? = zip.getEntry(name)?.let { e ->
            val bytes = zip.getInputStream(e).use { readCapped(it, minOf(PART_LIMIT, budget)) }
            budget -= bytes.size
            // Some programs write every Excel element with the prefix x: ; it means the same.
            String(bytes, Charsets.UTF_8).let { if (name.startsWith("xl/")) it.replace("<x:", "<").replace("</x:", "</") else it }
        }
        fun numbered(prefix: String): List<String> = names()
            .mapNotNull { n -> Regex("^${Regex.escape(prefix)}(\\d+)\\.xml$").find(n)?.let { it.groupValues[1].toInt() to n } }
            .sortedBy { it.first }.map { it.second }
        fun names(): List<String> = zip.entries().toList().map { it.name }
    }

    /** The text part of a Word file; Word online calls it document2.xml. */
    fun wordXml(file: File): String = ZipFile(file).use { wordXml(Parts(it)) }

    private fun wordXml(parts: Parts): String = parts.read("word/document.xml")
        ?: parts.names().firstOrNull { WORD_PART.matches(it) }?.let(parts::read) ?: error("not a Word document")

    /** The sheets of a workbook in his order; reading stops when [room] characters are gathered. */
    fun workbook(file: File, room: Int = TEXT_LIMIT): List<Sheet> = ZipFile(file).use { workbook(Parts(it), room) }

    private fun workbook(parts: Parts, room: Int): List<Sheet> {
        val shared = parts.read("xl/sharedStrings.xml")?.let(::sharedStrings).orEmpty()
        val map = parts.read("xl/_rels/workbook.xml.rels")?.let { rels(it, "xl/") }.orEmpty()
        val book = parts.read("xl/workbook.xml")
        val dates = SheetDates.of(parts.read("xl/styles.xml"), book)
        val named = book?.let(::sheets).orEmpty().mapNotNull { (name, id) -> map[id]?.let { name to it } }
        val list = named.ifEmpty { parts.numbered("xl/worksheets/sheet").mapIndexed { i, n -> "${i + 1}" to n } }
        var left = room
        return list.takeWhile { left > 0 }.map { (name, part) ->
            Sheet(name, sheetCells(parts.read(part).orEmpty(), shared, dates))
                .also { sheet -> left -= sheet.rows.sumOf { row -> row.sumOf { it.length + 1 } } }
        }
    }

    private fun slides(parts: Parts): List<String> {
        val map = parts.read("ppt/_rels/presentation.xml.rels")?.let { rels(it, "ppt/") }.orEmpty()
        val ordered = parts.read("ppt/presentation.xml")?.let(::slideIds)?.mapNotNull { map[it] }.orEmpty()
        return ordered.ifEmpty { parts.numbered("ppt/slides/slide") }
    }

    /** Every slide with its words, for showing the presentation whole. */
    fun slideTexts(file: File): List<String> = ZipFile(file).use { zip ->
        val parts = Parts(zip)
        slides(parts).mapIndexed { at, name -> "Slide ${at + 1}:\n" + slideText(parts.read(name).orEmpty()) }
    }

    override suspend fun extractText(file: File): String = ZipFile(file).use { zip ->
        val parts = Parts(zip)
        val out = StringBuilder()
        fun add(s: String) { if (out.length < TEXT_LIMIT) out.append(s.take(TEXT_LIMIT - out.length)) }
        when (file.extension.lowercase()) {
            "docx" -> {
                add(docxText(wordXml(parts)))
                val notes = parts.read("word/footnotes.xml")?.let(::docxText).orEmpty()
                if (notes.isNotBlank()) add("\n\nFootnotes:\n" + notes)
            }
            "pptx" -> slides(parts).forEachIndexed { i, n ->
                if (out.length < TEXT_LIMIT)
                    add((if (i > 0) "\n\n" else "") + "Slide ${i + 1}:\n" + slideText(parts.read(n).orEmpty()))
            }
            else -> workbook(parts, TEXT_LIMIT).forEachIndexed { i, sheet ->
                add((if (i > 0) "\n\n" else "") + "Sheet: ${sheet.name}\n" + sheet.rows.joinToString("\n", transform = ::rowText))
            }
        }
        out.toString()
    }
}
