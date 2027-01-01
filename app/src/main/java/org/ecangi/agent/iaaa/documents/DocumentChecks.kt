package org.ecangi.agent.iaaa.documents

import java.io.DataInputStream
import java.io.File

/** Reopen the bytes after closing the writer. A recognizable extension alone is never a receipt. */
internal object DocumentChecks {
    fun verify(request: DocumentRequest, file: File, pages: Int?, pdfPages: (File) -> Int): List<String> {
        require(file.length() in 1..20L * 1024 * 1024) { "ملف فارغ أو يتجاوز 20 ميغابايت" }
        return when (request.format) {
            DocumentFormat.CSV -> {
                val rows = DocumentContentVerifier.csv(request, file.readBytes())
                listOf("CSV: $rows rows")
            }
            DocumentFormat.JSON -> {
                DocumentContentVerifier.json(request, file.readBytes())
                listOf("JSON parsed")
            }
            DocumentFormat.MD, DocumentFormat.HTML -> {
                require(file.readText() == TextDocuments.content(request)) { "النص المكتوب لا يطابق الطلب" }
                listOf("UTF-8 text read back")
            }
            DocumentFormat.DOCX, DocumentFormat.XLSX -> OfficeContentVerifier.verify(request, file)
            DocumentFormat.PPTX -> SlideContentVerifier.verify(request, file)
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

    internal fun csvRows(text: String): Int = DocumentContentVerifier.csvCells(text).size
}
