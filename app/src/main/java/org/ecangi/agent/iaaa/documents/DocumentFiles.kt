package org.ecangi.agent.iaaa.documents

import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files

/** Keep authored files shareable without exposing the adjacent private attachments. */
internal class DocumentFiles(
    private val root: File,
    private val pdfWriter: (File, DocumentRequest, () -> Unit) -> Int,
    private val pdfPages: (File) -> Int
) {
    data class Receipt(val file: String, val bytes: Long, val checks: List<String>)

    fun create(request: DocumentRequest, checkActive: () -> Unit = {}): Receipt {
        val dir = File(root, AUTHORED)
        if (!dir.isDirectory) dir.mkdirs()
        require(dir.isDirectory && dir.canonicalFile == File(root.canonicalFile, AUTHORED)) {
            "تعذّر فتح مجلّد المستندات"
        }
        val staging = File.createTempFile(".pending-", ".tmp", dir)
        try {
            checkActive()
            val pages = when (request.format) {
                DocumentFormat.DOCX, DocumentFormat.XLSX -> { OoxmlDocuments.write(request, staging); null }
                DocumentFormat.PDF -> pdfWriter(staging, request, checkActive)
                else -> { staging.writeText(TextDocuments.content(request)); null }
            }
            val structuralChecks = DocumentChecks.verify(request, staging, pages, pdfPages)
            val checks = if (request.format == DocumentFormat.PDF) {
                DocumentPdfWriter.verifyVisibleContent(staging, request, root, checkActive)
                structuralChecks + "PDF: all rendered pages match reference"
            } else structuralChecks
            val bytes = staging.length()
            checkActive()
            val name = publish(dir, staging, stem(request.title), request.format.extension, checkActive)
            return Receipt("$AUTHORED/$name", bytes, checks)
        } finally {
            // Only the unpublished scratch file created by this call can be removed.
            if (staging.exists()) staging.delete()
        }
    }

    companion object {
        const val AUTHORED = "created"

        fun directory(filesDir: File) = File(filesDir, "documents/$AUTHORED")

        private fun stem(title: String): String = title
            .replace(Regex("[^\\p{L}\\p{M}\\p{N} ._-]"), "_")
            .replace(Regex("[. ]{2,}"), " ")
            .take(60).trim(' ', '.', '_')
            .ifBlank { "document" }

        @Synchronized
        private fun publish(
            dir: File, staging: File, stem: String, extension: String, checkActive: () -> Unit
        ): String {
            for (index in 1..10_000) {
                checkActive()
                val suffix = if (index == 1) "" else "-$index"
                val name = "$stem$suffix.$extension"
                try {
                    Files.move(staging.toPath(), File(dir, name).toPath())
                    return name
                } catch (_: FileAlreadyExistsException) {
                    // Try a new name; never remove or replace the existing document.
                }
            }
            error("تعذّر إيجاد اسم ملف متاح")
        }
    }
}
