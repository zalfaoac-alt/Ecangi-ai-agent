package org.ecangi.agent.iaaa.documents

import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files

/** Keep authored files shareable without exposing the adjacent private attachments. */
internal class DocumentFiles(
    private val root: File,
    private val pdfWriter: (File, DocumentRequest, () -> Unit) -> Int,
    private val pdfPages: (File) -> Int,
    private val pdfWords: ((File) -> String)? = null
) {
    data class Receipt(val file: String, val bytes: Long, val checks: List<String>,
                       val readBack: Boolean, val contentVerified: Boolean, val sha256: String,
                       /** False: the file is there, but its version and draft state could not be written down. */
                       val sourceKept: Boolean = true)

    /** The folder of the documents Eagle made; never a link to somewhere else. */
    fun authored(): File {
        val dir = File(root, AUTHORED)
        if (!dir.isDirectory) dir.mkdirs()
        require(dir.isDirectory && dir.canonicalFile == File(root.canonicalFile, AUTHORED)) {
            "تعذّر فتح مجلّد المستندات"
        }
        return dir
    }

    /** A document Eagle made, or a file he attached; when both have the name, the one touched last. */
    fun find(name: String): File? {
        val leaf = name.removePrefix("$AUTHORED/")
        if (!LEAF.matches(leaf) || ".." in leaf) return null
        val places = if (leaf != name) listOf(authored()) else listOf(authored(), root)
        return places.map { File(it, leaf) }
            .filter { it.isFile && it.canonicalFile.parentFile == it.parentFile?.canonicalFile }
            .maxByOrNull { it.lastModified() }
    }

    fun isAuthored(file: File): Boolean = file.canonicalFile.parentFile == authored().canonicalFile

    fun create(request: DocumentRequest, checkActive: () -> Unit = {}): Receipt = save(
        request.title + if (request.draft) " - " + org.ecangi.agent.cleanv2.tr("مسودة") else "",
        request.format.extension, checkActive
    ) { staging ->
        val pages = when (request.format) {
            DocumentFormat.DOCX, DocumentFormat.XLSX, DocumentFormat.PPTX -> {
                OoxmlDocuments.write(request, staging); null
            }
            DocumentFormat.PDF -> pdfWriter(staging, request, checkActive)
            else -> { staging.writeText(TextDocuments.content(request)); null }
        }
        DocumentChecks.verify(request, staging, pages, pdfPages) +
            listOfNotNull(pdfWords?.takeIf { pages != null }?.let { PdfWords.check(request, it(staging)) })
    }

    /** Writes with [write], which returns its own checks, then publishes under a new name and reads it again. */
    fun save(title: String, extension: String, checkActive: () -> Unit, write: (File) -> List<String>): Receipt {
        val dir = authored()
        val staging = File.createTempFile(".pending-", ".tmp", dir)
        try {
            checkActive()
            val checks = write(staging)
            val bytes = staging.length()
            val digest = org.ecangi.agent.iaaa.FileWriteProof.digest(staging.readBytes())
            checkActive()
            val name = publish(dir, staging, stem(title), extension, checkActive)
            val finalFile = File(dir, name)
            // Reopen the published file, not only the unpublished scratch file. If this read-back
            // fails, keep the authored file but report the missing proof rather than claiming success.
            val readBack = runCatching {
                finalFile.isFile && finalFile.canonicalFile == File(dir.canonicalFile, name) &&
                    finalFile.length() == bytes &&
                    org.ecangi.agent.iaaa.FileWriteProof.digest(finalFile.readBytes()) == digest
            }.getOrDefault(false)
            return Receipt("$AUTHORED/$name", bytes, checks, readBack,
                readBack && extension != DocumentFormat.PDF.extension, digest)
        } finally {
            // Only the unpublished scratch file created by this call can be removed.
            if (staging.exists()) staging.delete()
        }
    }

    companion object {
        const val AUTHORED = "created"
        private val LEAF = Regex("[^./\\\\\\s][^/\\\\]*")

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
