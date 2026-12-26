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
    data class Receipt(val file: String, val bytes: Long, val checks: List<String>,
                       val readBack: Boolean, val contentVerified: Boolean, val sha256: String)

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
                DocumentFormat.DOCX, DocumentFormat.XLSX, DocumentFormat.PPTX -> {
                    OoxmlDocuments.write(request, staging); null
                }
                DocumentFormat.PDF -> pdfWriter(staging, request, checkActive)
                else -> { staging.writeText(TextDocuments.content(request)); null }
            }
            val checks = DocumentChecks.verify(request, staging, pages, pdfPages)
            val bytes = staging.length()
            val digest = org.ecangi.agent.iaaa.FileWriteProof.digest(staging.readBytes())
            checkActive()
            val name = publish(dir, staging, stem(request.title), request.format.extension, checkActive)
            val finalFile = File(dir, name)
            // Reopen the published file, not only the unpublished scratch file. If this read-back
            // fails, keep the authored file but report the missing proof rather than claiming success.
            val readBack = runCatching {
                finalFile.isFile && finalFile.canonicalFile == File(dir.canonicalFile, name) &&
                    finalFile.length() == bytes &&
                    org.ecangi.agent.iaaa.FileWriteProof.digest(finalFile.readBytes()) == digest
            }.getOrDefault(false)
            return Receipt("$AUTHORED/$name", bytes, checks, readBack,
                readBack && request.format != DocumentFormat.PDF, digest)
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
