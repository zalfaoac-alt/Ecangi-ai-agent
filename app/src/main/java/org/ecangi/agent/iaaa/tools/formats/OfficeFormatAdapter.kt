package org.ecangi.agent.iaaa.tools.formats

import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import org.json.JSONObject

/**
 * Word (.docx), Excel (.xlsx) and PowerPoint (.pptx) files are zip folders of XML. Their text is read straight
 * from that XML (no library): paragraphs, table cells and slides in their real order (from the relationship
 * files); spreadsheets as rows labelled by cell address. Parts are read with real byte limits (a file that claims to be small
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
        private val SHEET = Regex("""<(?:\w+:)?sheet(?=\s)[^>]*>""")
        private val SLIDE_ID = Regex("<p:sldId\\s[^>]*?r:id=\"([^\"]*)\"")
        private val REL = Regex("""<(?:\w+:)?Relationship(?=\s)[^>]*>""")
        private val ATTR = Regex("""\s([\w:.\-]+)\s*=\s*("([^"]*)"|'([^']*)')""")
        private val DIMENSION = Regex("""<(?:\w+:)?dimension(?=\s)[^>]*>""")
        private val REF = Regex("""([A-Z]{1,3})([1-9]\d{0,6})""")
        private val ROW = Regex("""<(?:\w+:)?row(?=\s|/|>)([^>]*?)(?:/>|>(.*?)</(?:\w+:)?row>)""", RegexOption.DOT_MATCHES_ALL)
        private val PHONETIC = Regex("""<rPh(?=\s|>)[^>]*>.*?</rPh>""", RegexOption.DOT_MATCHES_ALL)
        private val FORMULA_TAG = Regex("""<f(?=\s|/|>)[^>]*>""")
        private val ANY_FORMULA = Regex("""<f(?=\s|/|>)""")
        private val FORMULA = Regex("""<f(?:\s[^>]*)?>([^<]*)</f>""")
        private val ENTITY = Regex("""&(lt|gt|quot|apos|amp|#x[0-9a-fA-F]{1,6}|#[0-9]{1,7});""")

        private fun attrs(tag: String) = ATTR.findAll(tag).associate { it.groupValues[1] to
            unescape(it.groups[3]?.value ?: it.groupValues[4]) }

        fun unescape(s: String): String = ENTITY.replace(s) { m ->
            when (val t = m.groupValues[1]) {
                "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "amp" -> "&"
                else -> {
                    val code = if (t.startsWith("#x")) t.drop(2).toIntOrNull(16) else t.drop(1).toIntOrNull()
                    if (code != null && code in 1..0x10FFFF && code !in 0xD800..0xDFFF)
                        String(Character.toChars(code)) else m.value
                }
            }
        }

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
            pieces(xml, "<si>", "</si>").map { si -> T.findAll(si.replace(PHONETIC, "")).joinToString("") { unescape(it.groupValues[1]) } }

        private fun columnNumber(letters: String): Int = letters.fold(0) { n, c -> n * 26 + (c - 'A' + 1) }
        internal fun columnName(index: Int): String {
            var value = index
            val name = StringBuilder()
            while (value > 0) { value--; name.append(('A'.code + value % 26).toChar()); value /= 26 }
            return name.reverse().toString()
        }

        /** numFmtId is kept as raw metadata; no number or formula is silently evaluated or converted. */
        private fun numberFormats(xml: String): List<String?> {
            val custom = Regex("""<numFmt(?=\s)[^>]*>""").findAll(xml).map { attrs(it.value) }
                .mapNotNull { a -> a["numFmtId"]?.let { id -> a["formatCode"]?.let { id to it } } }.toMap()
            val xfs = pieces(xml, "<cellXfs", "</cellXfs>").firstOrNull().orEmpty()
            return Regex("""<xf(?=\s|/|>)[^>]*>""").findAll(xfs).map { m ->
                val id = attrs(m.value)["numFmtId"]
                when (id) { null, "0" -> null; "9", "10" -> "%"; else -> custom[id] ?: "built-in #$id" }
            }.toList()
        }

        fun sheetRows(xml: String, shared: List<String>, formats: List<String?> = emptyList(), limit: Int = TEXT_LIMIT): List<String> {
            val output = mutableListOf<String>()
            var used = 0
            var previousRow = 0
            val declared = DIMENSION.find(xml)?.value?.let { attrs(it)["ref"] }?.substringAfterLast(':')?.let { REF.matchEntire(it) }
            val width = declared?.groupValues?.get(1)?.let(::columnNumber)?.takeIf { it <= 16_384 }
            val height = declared?.groupValues?.get(2)?.toIntOrNull()?.takeIf { it <= 1_048_576 }
            for (row in ROW.findAll(xml)) {
                if (used >= limit) break
                // A valid explicit row or cell reference wins. Compact ranges preserve blanks without expanding them.
                val rowCells = cells(row.groupValues[2])
                val inferred = rowCells.firstOrNull()?.let { attrs(it.first)["r"] }?.let { REF.matchEntire(it) }
                    ?.groupValues?.get(2)?.toIntOrNull()
                val rowNumber = attrs(row.groupValues[1])["r"]?.toIntOrNull() ?: inferred ?: previousRow + 1
                require(rowNumber in 1..1_048_576 && rowNumber > previousRow) { "invalid spreadsheet row" }
                if (rowNumber > previousRow + 1) {
                    val gap = "Rows ${previousRow + 1}–${rowNumber - 1}: blank"
                    output += gap
                    used += gap.length + 1
                }
                previousRow = rowNumber
                var lastCol = 0
                val line = StringBuilder("Row $rowNumber:")
                fun add(entry: String) {
                    if (used + line.length < limit)
                        line.append(" ").append(entry.take((limit - used - line.length - 1).coerceAtLeast(0))).append(";")
                }
                for ((raw, body) in rowCells) {
                    if (used + line.length >= limit) break
                    val a = attrs(raw)
                    val explicit = a["r"]?.let { requireNotNull(REF.matchEntire(it)) { "invalid cell address" } }
                    val col = explicit?.groupValues?.get(1)?.let(::columnNumber) ?: lastCol + 1
                    require(col in 1..16_384 && col > lastCol &&
                        (explicit == null || explicit.groupValues[2].toInt() == rowNumber)) { "invalid cell order" }
                    if (col > lastCol + 1)
                        add("${columnName(lastCol + 1)}$rowNumber:${columnName(col - 1)}$rowNumber=blank")
                    lastCol = col
                    val address = "${columnName(col)}$rowNumber"
                    val value = V.find(body)?.groupValues?.get(1)?.let(::unescape)
                    val decoded = when (a["t"]) {
                        "s" -> requireNotNull(value?.toIntOrNull()?.let { shared.getOrNull(it) }) { "Invalid Excel shared string at $address" }
                        "inlineStr" -> T.findAll(body.replace(PHONETIC, "")).joinToString("") { unescape(it.groupValues[1]) }
                        else -> value
                    }
                    fun quoted(x: String) = JSONObject.quote(x.take((limit - used - line.length).coerceAtLeast(0)))
                    val formula = FORMULA.find(body)?.groupValues?.get(1)?.takeIf(String::isNotEmpty)?.let(::unescape)
                    val formulaAttrs = FORMULA_TAG.find(body)?.value?.let(::attrs).orEmpty()
                    val formulaDetails = listOf("t", "si", "ref").mapNotNull { k ->
                        formulaAttrs[k]?.let { " $k=${quoted(it)}" }
                    }.joinToString("")
                    val valueText = decoded?.let(::quoted) ?: "blank"
                    val expression = formula?.let { "formula=${quoted(it)}, cached=$valueText" }
                        ?: if (ANY_FORMULA.containsMatchIn(body)) "formula not stored here, cached=$valueText" else valueText
                    val format = a["s"]?.toIntOrNull()?.let { formats.getOrNull(it) }?.let { ", format=${quoted(it)}" }.orEmpty()
                    add("$address=$expression$formulaDetails$format")
                }
                if (rowCells.isEmpty()) add("blank")
                else if (width != null && width > lastCol)
                    add("${columnName(lastCol + 1)}$rowNumber:${columnName(width)}$rowNumber=blank")
                output += line.toString().trimEnd(';')
                used += line.length + 1
            }
            if (used < limit && height != null && height > previousRow)
                output += "Rows ${previousRow + 1}–$height: blank"
            return output
        }

        /** (attributes, body) of each <c …> cell of one row, linear. */
        private fun cells(row: String): List<Pair<String, String>> {
            val out = ArrayList<Pair<String, String>>()
            var i = row.indexOf("<c")
            while (i >= 0) {
                val next = row.getOrNull(i + 2)
                if (next?.isWhitespace() != true && next != '>' && next != '/') { i = row.indexOf("<c", i + 2); continue }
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
        fun rels(xml: String, base: String): Map<String, String> = REL.findAll(xml).map { attrs(it.value) }.mapNotNull { a ->
            val id = a["Id"] ?: return@mapNotNull null
            val target = a["Target"] ?: return@mapNotNull null
            if (a["TargetMode"] == "External") null else id to (if (target.startsWith("/")) target.drop(1) else base + target)
        }.toMap()

        fun sheets(workbookXml: String): List<Pair<String, String>> = SHEET.findAll(workbookXml).map { m ->
            val a = attrs(m.value)
            requireNotNull(a["name"]) { "Excel sheet name missing" } to
                requireNotNull(a["r:id"]) { "Excel sheet identifier missing" }
        }.toList()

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

    override suspend fun extractText(file: File): String = extractWithScope(file).text

    override suspend fun extractWithScope(file: File): FileFormatAdapter.TextResult = ZipFile(file).use { zip ->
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
        var truncated = false
        fun add(s: String) {
            val room = (TEXT_LIMIT - out.length).coerceAtLeast(0)
            if (s.length > room) truncated = true
            if (room > 0) out.append(s.take(room))
        }
        when (file.extension.lowercase()) {
            "docx" -> add(docxText(read("word/document.xml") ?: error("not a Word document")))
            "pptx" -> {
                val map = read("ppt/_rels/presentation.xml.rels")?.let { rels(it, "ppt/") }.orEmpty()
                val ordered = read("ppt/presentation.xml")?.let(::slideIds)?.mapNotNull { map[it] }.orEmpty()
                    .ifEmpty { numbered("ppt/slides/slide") }
                ordered.forEachIndexed { i, n ->
                    if (out.length >= TEXT_LIMIT) truncated = true
                    else add((if (i > 0) "\n\n" else "") + "Slide ${i + 1}:\n" + slideText(read(n).orEmpty()))
                }
            }
            else -> {
                fun part(name: String, root: String) = read(name)?.let { ExcelXml.canonical(it, root) }
                val shared = part("xl/sharedStrings.xml", "sst")?.let(::sharedStrings).orEmpty()
                val formats = part("xl/styles.xml", "styleSheet")?.let(::numberFormats).orEmpty()
                val book = part("xl/workbook.xml", "workbook")
                val relationships = part("xl/_rels/workbook.xml.rels", "Relationships")
                val list = if (book == null && relationships == null) {
                    numbered("xl/worksheets/sheet").mapIndexed { i, n -> "${i + 1}" to n }
                } else {
                    require(book != null && relationships != null) { "Incomplete Excel workbook metadata" }
                    val sheetPaths = rels(relationships, "xl/")
                    sheets(book).map { (name, id) ->
                        val path = requireNotNull(sheetPaths[id]) { "Excel sheet relationship missing" }
                        require(path.startsWith("xl/") && path.split('/').none { it == ".." || it.isEmpty() }) {
                            "Invalid Excel sheet part"
                        }
                        require(zip.getEntry(path) != null) { "Excel sheet part missing" }
                        name to path
                    }
                }
                require(list.isNotEmpty()) { "Excel worksheets missing" }
                list.forEachIndexed { i, (name, n) ->
                    if (out.length >= TEXT_LIMIT) truncated = true
                    else {
                        val worksheet = requireNotNull(part(n, "worksheet")) { "Excel worksheet missing" }
                        add((if (i > 0) "\n\n" else "") + "Sheet: $name\n" +
                            sheetRows(worksheet, shared, formats, TEXT_LIMIT - out.length + 1).joinToString("\n"))
                    }
                }
            }
        }
        FileFormatAdapter.TextResult(out.toString(), truncated, TEXT_LIMIT)
    }
}
