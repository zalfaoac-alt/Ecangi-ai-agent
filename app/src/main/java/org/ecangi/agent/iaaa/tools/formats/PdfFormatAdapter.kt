package org.ecangi.agent.iaaa.tools.formats

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

class PdfFormatAdapter : FileFormatAdapter {
    private val maxBytes = 20L * 1024 * 1024
    private val maxPages = 50

    override fun supports(file: File): Boolean =
        file.extension.equals("pdf", ignoreCase = true)

    override suspend fun extractText(file: File): String {
        require(file.exists()) { "file not found: ${file.name}" }
        require(file.length() <= maxBytes) {
            "file too large (max 20MB): ${file.length()} bytes"
        }
        return PDDocument.load(file).use { doc ->
            PDFTextStripper().apply {
                startPage = 1
                endPage = minOf(doc.numberOfPages, maxPages)
            }.getText(doc)
        }
    }
}
