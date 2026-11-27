package org.ecangi.agent.iaaa.tools.formats

import java.io.File
import java.util.zip.ZipFile

/**
 * Word (.docx), Excel (.xlsx) and PowerPoint (.pptx) files are zip folders of XML. Their text is read straight
 * from that XML (no library): paragraphs, table cells and slides in order; spreadsheets as rows "a | b | c".
 */
class OfficeFormatAdapter : FileFormatAdapter {
    companion object {
        private const val MAX_XML = 20L * 1024 * 1024
        private val DOCX = Regex("<w:t(?:\\s[^>]*)?>([^<]*)</w:t>|</w:p>|<w:tab/>|<w:br/>|</w:tc>")
        private val SLIDE = Regex("<a:t>([^<]*)</a:t>|</a:p>")
        private val SI = Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL)
        private val T = Regex("<t(?:\\s[^>]*)?>([^<]*)</t>")
        private val ROW = Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL)
        private val CELL = Regex("<c\\s([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL)
        private val V = Regex("<v>([^<]*)</v>")
        private val SHEET_NAME = Regex("<sheet\\s[^>]*name=\"([^\"]*)\"")

        fun unescape(s: String): String = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&apos;", "'").replace("&amp;", "&")

        fun docxText(xml: String): String = buildString {
            DOCX.findAll(xml).forEach { m ->
                when {
                    m.value == "</w:p>" || m.value == "<w:br/>" -> append('\n')
                    m.value == "<w:tab/>" || m.value == "</w:tc>" -> append('\t')
                    else -> append(unescape(m.groupValues[1]))
                }
            }
        }.lines().joinToString("\n") { it.trimEnd() }.replace(Regex("\n{3,}"), "\n\n").trim()

        fun slideText(xml: String): String = buildString {
            SLIDE.findAll(xml).forEach { m -> if (m.value == "</a:p>") append('\n') else append(unescape(m.groupValues[1])) }
        }.trim()

        fun sharedStrings(xml: String): List<String> =
            SI.findAll(xml).map { si -> T.findAll(si.groupValues[1]).joinToString("") { unescape(it.groupValues[1]) } }.toList()

        fun sheetRows(xml: String, shared: List<String>): List<String> = ROW.findAll(xml).map { row ->
            CELL.findAll(row.groupValues[1]).map { c ->
                val attrs = c.groupValues[1]
                val body = c.groupValues[2]
                val v = V.find(body)?.groupValues?.get(1)
                when {
                    "t=\"s\"" in attrs -> v?.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                    "t=\"inlineStr\"" in attrs -> T.findAll(body).joinToString("") { unescape(it.groupValues[1]) }
                    else -> v?.let(::unescape).orEmpty()
                }
            }.joinToString(" | ").trimEnd(' ', '|')
        }.filter { it.isNotBlank() }.toList()

        fun sheetNames(workbookXml: String): List<String> = SHEET_NAME.findAll(workbookXml).map { unescape(it.groupValues[1]) }.toList()
    }

    override fun supports(file: File): Boolean = file.extension.lowercase() in setOf("docx", "xlsx", "pptx")

    override suspend fun extractText(file: File): String = ZipFile(file).use { zip ->
        fun read(name: String): String? = zip.getEntry(name)?.let { e ->
            require(e.size <= MAX_XML) { "part too large" }
            zip.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) }
        }
        fun numbered(prefix: String) = zip.entries().toList().map { it.name }
            .mapNotNull { n -> Regex("^${Regex.escape(prefix)}(\\d+)\\.xml$").find(n)?.let { it.groupValues[1].toInt() to n } }
            .sortedBy { it.first }.map { it.second }
        when (file.extension.lowercase()) {
            "docx" -> docxText(read("word/document.xml") ?: error("not a Word document"))
            "pptx" -> numbered("ppt/slides/slide").mapIndexed { i, n -> "Slide ${i + 1}:\n" + slideText(read(n).orEmpty()) }
                .joinToString("\n\n")
            else -> {
                val shared = read("xl/sharedStrings.xml")?.let(::sharedStrings).orEmpty()
                val names = read("xl/workbook.xml")?.let(::sheetNames).orEmpty()
                numbered("xl/worksheets/sheet").mapIndexed { i, n ->
                    "Sheet: " + (names.getOrNull(i) ?: "${i + 1}") + "\n" + sheetRows(read(n).orEmpty(), shared).joinToString("\n")
                }.joinToString("\n\n")
            }
        }
    }
}
