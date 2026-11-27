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
        private val SLIDE = Regex("<a:t>([^<]*)</a:t>|</a:p>")
        private val T = Regex("<t(?:\\s[^>]*)?>([^<]*)</t>")
        private val V = Regex("<v>([^<]*)</v>")
        private val SHEET = Regex("<sheet\\s[^>]*?name=\"([^\"]*)\"[^>]*?r:id=\"([^\"]*)\"")
        private val SLIDE_ID = Regex("<p:sldId\\s[^>]*?r:id=\"([^\"]*)\"")
        private val REL = Regex("<Relationship\\s[^>]*?Id=\"([^\"]*)\"[^>]*?Target=\"([^\"]*)\"")

        fun unescape(s: String): String = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&apos;", "'").replace("&amp;", "&")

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

        fun sheetRows(xml: String, shared: List<String>): List<String> = pieces(xml, "<row", "</row>").map { row ->
            cells(row).joinToString(" | ") { (attrs, body) ->
                val v = V.find(body)?.groupValues?.get(1)
                when {
                    "t=\"s\"" in attrs -> v?.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                    "t=\"inlineStr\"" in attrs -> T.findAll(body).joinToString("") { unescape(it.groupValues[1]) }
                    else -> v?.let(::unescape).orEmpty()
                }
            }.trimEnd(' ', '|')
        }.filter { it.isNotBlank() }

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
        fun rels(xml: String, base: String): Map<String, String> = REL.findAll(xml).associate {
            val target = it.groupValues[2]
            it.groupValues[1] to (if (target.startsWith("/")) target.drop(1) else base + target)
        }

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

    override suspend fun extractText(file: File): String = ZipFile(file).use { zip ->
        var budget = TOTAL_LIMIT
        fun read(name: String): String? = zip.getEntry(name)?.let { e ->
            val bytes = zip.getInputStream(e).use { readCapped(it, minOf(PART_LIMIT, budget)) }
            budget -= bytes.size
            String(bytes, Charsets.UTF_8)
        }
        fun numbered(prefix: String) = zip.entries().toList().map { it.name }
            .mapNotNull { n -> Regex("^${Regex.escape(prefix)}(\\d+)\\.xml$").find(n)?.let { it.groupValues[1].toInt() to n } }
            .sortedBy { it.first }.map { it.second }
        val out = StringBuilder()
        fun add(s: String) { if (out.length < TEXT_LIMIT) out.append(s.take(TEXT_LIMIT - out.length)) }
        when (file.extension.lowercase()) {
            "docx" -> add(docxText(read("word/document.xml") ?: error("not a Word document")))
            "pptx" -> {
                val map = read("ppt/_rels/presentation.xml.rels")?.let { rels(it, "ppt/") }.orEmpty()
                val ordered = read("ppt/presentation.xml")?.let(::slideIds)?.mapNotNull { map[it] }.orEmpty()
                    .ifEmpty { numbered("ppt/slides/slide") }
                ordered.forEachIndexed { i, n -> if (out.length < TEXT_LIMIT) add((if (i > 0) "\n\n" else "") + "Slide ${i + 1}:\n" + slideText(read(n).orEmpty())) }
            }
            else -> {
                val shared = read("xl/sharedStrings.xml")?.let(::sharedStrings).orEmpty()
                val map = read("xl/_rels/workbook.xml.rels")?.let { rels(it, "xl/") }.orEmpty()
                val named = read("xl/workbook.xml")?.let(::sheets).orEmpty().mapNotNull { (name, id) -> map[id]?.let { name to it } }
                val list = named.ifEmpty { numbered("xl/worksheets/sheet").mapIndexed { i, n -> "${i + 1}" to n } }
                list.forEachIndexed { i, (name, n) ->
                    if (out.length < TEXT_LIMIT) add((if (i > 0) "\n\n" else "") + "Sheet: $name\n" + sheetRows(read(n).orEmpty(), shared).joinToString("\n"))
                }
            }
        }
        out.toString()
    }
}
