package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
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
    fun verify(request: DocumentRequest, file: File, pages: Int?, pdfPages: (File) -> Int): List<String> {
        require(file.length() in 1..20L * 1024 * 1024) { "ملف فارغ أو يتجاوز 20 ميغابايت" }
        return when (request.format) {
            DocumentFormat.CSV -> {
                val bytes = file.readBytes()
                val rows = csvRows(bytes.toString(Charsets.UTF_8))
                require(rows == request.table!!.allRows.size) { "عدد صفوف CSV لا يطابق الطلب" }
                require(bytes.contentEquals(TextDocuments.content(request).toByteArray(Charsets.UTF_8))) {
                    "محتوى CSV لا يطابق الطلب"
                }
                listOf("CSV: $rows rows")
            }
            DocumentFormat.JSON -> {
                val bytes = file.readBytes()
                val parsed = JSONObject(bytes.toString(Charsets.UTF_8))
                require(parsed.getString("title") == request.title && parsed.getJSONObject("content").has("blocks")) {
                    "محتوى JSON غير مكتمل"
                }
                // This verifies our own newly authored canonical output, not arbitrary imported JSON.
                require(bytes.contentEquals(TextDocuments.content(request).toByteArray(Charsets.UTF_8))) {
                    "محتوى JSON لا يطابق الطلب"
                }
                listOf("JSON parsed")
            }
            DocumentFormat.MD, DocumentFormat.HTML -> {
                require(file.readText() == TextDocuments.content(request)) { "النص المكتوب لا يطابق الطلب" }
                listOf("UTF-8 text read back")
            }
            DocumentFormat.DOCX -> checkZip(file, OoxmlDocuments.wordParts, OoxmlDocuments.authoredParts(request))
            DocumentFormat.XLSX -> checkZip(file, OoxmlDocuments.sheetParts, OoxmlDocuments.authoredParts(request))
            DocumentFormat.PDF -> {
                val header = ByteArray(4).also { bytes ->
                    DataInputStream(file.inputStream()).use { it.readFully(bytes) }
                }.toString(Charsets.US_ASCII)
                require(header == "%PDF") { "ترويسة PDF غير صحيحة" }
                require(pages != null && pages > 0 && pdfPages(file) == pages) { "عدد صفحات PDF غير صحيح" }
                listOf("PDF header", "PDF: $pages pages")
            }
        }
    }

    private fun checkZip(file: File, parts: Map<String, String>, expected: Map<String, String>): List<String> {
        ZipFile(file).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            require(names.size == expected.size && names.toSet() == expected.keys) { "أجزاء Office لا تطابق الطلب" }
            val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            parser.setErrorHandler(object : DefaultHandler() {
                override fun error(e: SAXParseException) { throw e }
                override fun fatalError(e: SAXParseException) { throw e }
            })
            for ((name, root) in parts) {
                val entry = requireNotNull(zip.getEntry(name)) { "جزء Office مفقود: $name" }
                require(entry.size in 1..8_000_000) { "حجم جزء Office غير صالح: $name" }
                val expectedBytes = expected.getValue(name).toByteArray(Charsets.UTF_8)
                require(entry.size == expectedBytes.size.toLong()) { "محتوى Office لا يطابق الطلب: $name" }
                // Bound the read by the expected size; reject any excess or changed byte.
                val bytes = zip.getInputStream(entry).use { stream ->
                    val actual = ByteArray(expectedBytes.size)
                    DataInputStream(stream).readFully(actual)
                    require(stream.read() == -1) { "محتوى Office لا يطابق الطلب: $name" }
                    actual
                }
                require(bytes.contentEquals(expectedBytes)) { "محتوى Office لا يطابق الطلب: $name" }
                val xml = bytes.toString(Charsets.UTF_8)
                require("<!DOCTYPE" !in xml) { "جزء Office يحتوي تعريفًا خارجيًا" }
                val parsed = parser.parse(InputSource(StringReader(xml)))
                require(parsed.documentElement.localName == root) { "عنصر Office غير صالح: $name" }
            }
        }
        return listOf("Office ZIP opened", "Office: ${parts.size} XML parts parsed")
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
