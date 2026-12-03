package org.ecangi.agent.iaaa.documents

import java.io.File
import java.nio.file.FileAlreadyExistsException

/** Keep authored files shareable without exposing the adjacent private attachments. */
internal class DocumentFiles(
    private val root: File,
    private val pdfWriter: (File, DocumentRequest, () -> Unit) -> Int,
    private val pdfPages: (File) -> Int,
    private val pdfText: ((File) -> List<String>)? = null
) {
    data class Receipt(val file: String, val bytes: Long, val sha256: String, val checks: DocumentChecks.Verification)

    fun create(request: DocumentRequest, checkActive: () -> Unit = {}): Receipt {
        val dir = File(root, AUTHORED)
        if (!dir.isDirectory) dir.mkdirs()
        require(dir.isDirectory && dir.canonicalFile == File(root.canonicalFile, AUTHORED)) {
            "تعذّر فتح مجلّد المستندات"
        }
        return AtomicOutput.stage(dir) { staging ->
            checkActive()
            val pages = when (request.format) {
                DocumentFormat.DOCX, DocumentFormat.XLSX -> { OoxmlDocuments.write(request, staging); null }
                DocumentFormat.PDF -> pdfWriter(staging, request, checkActive)
                else -> { staging.writeText(TextDocuments.content(request)); null }
            }
            val checks = DocumentChecks.verify(request, staging, pages, pdfText, pdfPages)
            val proof = AtomicOutput.proof(staging, checkActive)
            val name = publish(dir, staging, stem(request.title), request.format.extension, checkActive)
            Receipt("$AUTHORED/$name", proof.bytes, proof.sha256, checks)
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
                    AtomicOutput.publish(staging, File(dir, name), checkActive)
                    return name
                } catch (_: FileAlreadyExistsException) {
                    // Try a new name; never remove or replace the existing document.
                }
            }
            error("تعذّر إيجاد اسم ملف متاح")
        }
    }
}
