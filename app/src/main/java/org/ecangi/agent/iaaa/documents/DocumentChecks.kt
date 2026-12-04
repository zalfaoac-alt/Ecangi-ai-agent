package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import org.json.JSONArray
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.text.Normalizer
import org.ecangi.agent.iaaa.tools.formats.OfficeFormatAdapter
import java.io.DataInputStream
import java.io.File
import java.io.StringReader
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

/** Reopen the bytes after closing the writer. A recognizable extension alone is never a receipt. */
internal object DocumentChecks {
    data class Verification(val structural: List<String>, val content: List<String>) {
        val all get() = structural + content
        val contentVerified get() = content.isNotEmpty()
    }

    fun verify(request: DocumentRequest, file: File, pages: Int?, pdfText: ((File) -> List<String>)? = null,
               pdfPages: (File) -> Int): Verification {
        require(file.length() in 1..20L * 1024 * 1024) { "ملف فارغ أو يتجاوز 20 ميغابايت" }
        return when (request.format) {
            DocumentFormat.CSV -> {
                val actual = file.readText()
                val rows = csvRows(actual)
                require(rows == request.table!!.allRows.size) { "عدد صفوف CSV لا يطابق الطلب" }
                require(actual == TextDocuments.content(request)) { "قيم CSV لا تطابق الطلب" }
                Verification(listOf("CSV: $rows rows"), listOf("CSV values matched"))
            }
            DocumentFormat.JSON -> {
                val actual = JSONObject(file.readText())
                val expected = JSONObject().put("title", request.title).put("content", request.content)
                require(jsonValue(actual) == jsonValue(expected)) { "قيم JSON لا تطابق الطلب" }
                Verification(listOf("JSON parsed"), listOf("JSON values matched"))
            }
            DocumentFormat.MD, DocumentFormat.HTML -> {
                require(file.readText() == TextDocuments.content(request)) { "النص المكتوب لا يطابق الطلب" }
                Verification(listOf("UTF-8 document opened"), listOf("UTF-8 text read back"))
            }
            DocumentFormat.DOCX -> {
                val parts = checkZip(file, OoxmlDocuments.wordParts)
                require(parts.getValue("_rels/.rels").documentElement.children("Relationship").single()
                    .getAttribute("Target") == "word/document.xml") { "صلة مستند Word غير صالحة" }
                verifyWord(request, parts.getValue("word/document.xml"))
                Verification(listOf("Office ZIP opened", "Office parts parsed"), listOf("Paragraphs, tables and cells matched"))
            }
            DocumentFormat.XLSX -> {
                val parts = checkZip(file, OoxmlDocuments.sheetParts)
                verifyExcel(request, parts)
                Verification(listOf("Office ZIP opened", "Office parts parsed"), listOf("Cell addresses, values and types matched"))
            }
            DocumentFormat.PDF -> {
                val header = ByteArray(4).also { bytes ->
                    DataInputStream(file.inputStream()).use { it.readFully(bytes) }
                }.toString(Charsets.US_ASCII)
                require(header == "%PDF") { "ترويسة PDF غير صحيحة" }
                require(pages != null && pages > 0 && pdfPages(file) == pages) { "عدد صفحات PDF غير صحيح" }
                val actual = pdfText?.invoke(file)
                val content = if (actual == null) emptyList() else {
                    require(actual.any { pdfContentMatches(pdfExpected(request), it) }) { "النص المقروء من PDF لا يطابق الطلب" }
                    listOf("PDF extracted text matched")
                }
                Verification(listOf("PDF header", "PDF: $pages pages"), content)
            }
        }
    }

    private fun pdfExpected(request: DocumentRequest): String = buildString {
        appendLine(request.title)
        request.blocks.forEach { block ->
            when (block) {
                is DocumentBlock.Heading -> appendLine(block.text)
                is DocumentBlock.Paragraph -> appendLine(block.text)
                is DocumentBlock.Bullets -> block.items.forEach { appendLine("• $it") }
                is DocumentBlock.Table -> block.data.allRows.forEach { appendLine(it.joinToString(" | ")) }
            }
        }
    }

    private fun pdfComparable(value: String): String = Normalizer.normalize(buildString(value.length) {
        value.forEach { ch ->
            // Undo Arabic presentation shaping only. Compatibility-normalizing the whole text
            // would collapse meaning-bearing superscripts, units, and other characters.
            if (ch in '\uFB50'..'\uFDFF' || ch in '\uFE70'..'\uFEFC') {
                val display = Normalizer.normalize(ch.toString(), Normalizer.Form.NFKC)
                if (display.all { it in '\u0600'..'\u06FF' || it == ' ' }) append(display) else append(ch)
            } else append(ch)
        }
    }, Normalizer.Form.NFC)
        .filterNot { it in "\u200e\u200f\u202a\u202b\u202c\u202d\u202e\u2066\u2067\u2068\u2069" }
        .replace(Regex("""[\s\p{Z}]+"""), " ").trim()

    /** Android writes RTL glyphs visually. PDFBox reads line geometry, with RTL letters already decoded. */
    internal fun pdfContentMatches(expected: String, observed: String): Boolean {
        val target = pdfComparable(expected)
        var at = 0
        fun rtl(word: String): Boolean = word.firstOrNull { it.isLetter() }?.let {
            val direction = Character.getDirectionality(it)
            direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC || direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT
        } == true
        for (line in observed.lineSequence().map(::pdfComparable).filter { it.isNotEmpty() }) {
            val words = line.split(' ').toMutableList()
            var first = 0
            while (first < words.size) {
                if (!rtl(words[first])) { first++; continue }
                var last = first + 1
                while (last < words.size && rtl(words[last])) last++
                words.subList(first, last).reverse()
                first = last
            }
            val logical = words.joinToString(" ")
            // PDF line wrapping can split even an identifier. Preserve spaces inside a line;
            // a line break can be either a real word boundary or a visual wrap with no source space.
            if (at > 0 && target.getOrNull(at) == ' ') at++
            if (!target.startsWith(logical, at)) return false
            at += logical.length
        }
        return at == target.length && target.isNotBlank()
    }

    private fun jsonValue(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { jsonValue(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { jsonValue(value.get(it)) }
        is Number -> value.toString().toBigDecimal().stripTrailingZeros()
        JSONObject.NULL -> null
        else -> value
    }

    private fun Element.children(name: String? = null): List<Element> =
        (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { name == null || it.localName == name }

    private fun normalizedNewlines(s: String) = s.replace("\r\n", "\n").replace('\r', '\n')

    private fun paragraph(p: Element) = buildString {
        p.children("r").flatMap { it.children() }.forEach { run ->
            when (run.localName) { "t" -> append(run.textContent); "br" -> append('\n') }
        }
    }

    private fun verifyWord(request: DocumentRequest, doc: Document) {
        val observed = doc.documentElement.children("body").single().children().mapNotNull { child ->
            when (child.localName) {
                "p" -> paragraph(child)
                "tbl" -> child.children("tr").map { row -> row.children("tc").map { cell ->
                    cell.children("p").joinToString("\n", transform = ::paragraph)
                } }
                "sectPr" -> null
                else -> error("جزء غير متوقع في محتوى Word")
            }
        }
        val expected = buildList {
            add(normalizedNewlines(request.title))
            request.blocks.forEach { block ->
                when (block) {
                    is DocumentBlock.Heading -> add(normalizedNewlines(block.text))
                    is DocumentBlock.Paragraph -> add(normalizedNewlines(block.text))
                    is DocumentBlock.Bullets -> block.items.forEach { add("• " + normalizedNewlines(it)) }
                    is DocumentBlock.Table -> add(block.data.allRows.map { row -> row.map { normalizedNewlines(it.toString()) } })
                }
            }
        }
        require(observed == expected) { "نص أو جدول Word لا يطابق الطلب" }
    }

    private fun verifyExcel(request: DocumentRequest, parts: Map<String, Document>) {
        val book = parts.getValue("xl/workbook.xml").documentElement.children("sheets").single().children("sheet").single()
        val relation = parts.getValue("xl/_rels/workbook.xml.rels").documentElement.children("Relationship").single()
        require(book.getAttribute("r:id") == relation.getAttribute("Id") &&
            relation.getAttribute("Target") == "worksheets/sheet1.xml" &&
            parts.getValue("_rels/.rels").documentElement.children("Relationship").single()
                .getAttribute("Target") == "xl/workbook.xml") { "صلة ورقة Excel غير صالحة" }
        val expected = request.table!!.allRows
        val observed = parts.getValue("xl/worksheets/sheet1.xml").documentElement
            .children("sheetData").single().children("row")
        require(observed.size == expected.size) { "عدد صفوف Excel لا يطابق الطلب" }
        observed.zip(expected).forEachIndexed { row, (element, values) ->
            val cells = element.children("c")
            require(element.getAttribute("r") == (row + 1).toString() && cells.size == values.size)
            cells.zip(values).forEachIndexed { col, (cell, expectedValue) ->
                require(cell.getAttribute("r") == OfficeFormatAdapter.columnName(col + 1) + (row + 1) &&
                    cell.children("f").isEmpty()) { "إحداثيات أو صيغة Excel غير مطلوبة" }
                val type = cell.getAttribute("t")
                val value = cell.children("v").singleOrNull()?.textContent
                val same = when (expectedValue) {
                    is Number -> type.isEmpty() && value?.toBigDecimalOrNull()?.compareTo(expectedValue.toString().toBigDecimal()) == 0
                    is Boolean -> type == "b" && value == (if (expectedValue) "1" else "0")
                    else -> type == "inlineStr" && cell.children("is").singleOrNull()?.children("t")
                        ?.joinToString("") { it.textContent } == normalizedNewlines(expectedValue.toString())
                }
                require(same) { "قيمة Excel لا تطابق الطلب" }
            }
        }
    }

    private fun checkZip(file: File, parts: Map<String, String>): Map<String, Document> =
        ZipFile(file).use { zip ->
            val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            parser.setErrorHandler(object : DefaultHandler() {
                override fun error(e: SAXParseException) { throw e }
                override fun fatalError(e: SAXParseException) { throw e }
            })
            parts.mapValues { (name, root) ->
                val entry = requireNotNull(zip.getEntry(name)) { "جزء Office مفقود: $name" }
                require(entry.size in 1..8_000_000) { "حجم جزء Office غير صالح: $name" }
                val xml = zip.getInputStream(entry).use { OfficeFormatAdapter.readCapped(it, 8_000_000) }.toString(Charsets.UTF_8)
                require("<!DOCTYPE" !in xml) { "جزء Office يحتوي تعريفًا خارجيًا" }
                parser.parse(InputSource(StringReader(xml))).also {
                    require(it.documentElement.localName == root) { "عنصر Office غير صالح: $name" }
                }
            }
        }

    internal fun csvRows(text: String): Int {
        var inQuotes = false
        var afterQuote = false
        var fieldStart = true
        var rows = 0
        var index = 0
        while (index < text.length) {
            val ch = text[index++]
            when {
                inQuotes && ch == '"' && text.getOrNull(index) == '"' -> index++
                inQuotes && ch == '"' -> { inQuotes = false; afterQuote = true }
                inQuotes -> Unit
                ch == '"' && fieldStart -> { inQuotes = true; fieldStart = false }
                ch == ',' -> { fieldStart = true; afterQuote = false }
                ch == '\r' || ch == '\n' -> {
                    if (ch == '\r' && text.getOrNull(index) == '\n') index++
                    rows++
                    fieldStart = true
                    afterQuote = false
                }
                ch == '"' || afterQuote -> throw IllegalArgumentException("خلية CSV غير صالحة")
                else -> fieldStart = false
            }
        }
        require(!inQuotes) { "خلية CSV غير مكتملة" }
        return rows + if (text.isNotEmpty() && text.last() !in "\r\n") 1 else 0
    }
}
