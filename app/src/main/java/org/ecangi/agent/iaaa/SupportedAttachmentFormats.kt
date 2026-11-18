package org.ecangi.agent.iaaa

/**
 * Android's picker can select any MIME type. Content extraction is deliberately
 * explicit: unknown binary formats receive metadata-only handling, never false OCR.
 */
object SupportedAttachmentFormats {
    enum class Kind { IMAGE, PDF, TEXT, BINARY_METADATA_ONLY }
    private val textSuffixes = setOf(
        "txt", "md", "markdown", "csv", "tsv", "json", "xml", "yaml", "yml",
        "html", "htm", "css", "js", "ts", "py", "kt", "java", "log", "ini",
        "toml", "sql", "sh", "gradle", "properties", "svg"
    )
    fun classify(mime: String, filename: String): Kind {
        val type = mime.lowercase().substringBefore(';').trim()
        val ext = filename.substringAfterLast('.', "").lowercase()
        return when {
            type.startsWith("image/") && ext != "svg" && type != "image/svg+xml" -> Kind.IMAGE
            type == "application/pdf" || ext == "pdf" -> Kind.PDF
            type.startsWith("text/") || type in setOf(
                "application/json", "application/xml", "application/javascript",
                "application/x-yaml", "application/sql", "application/x-sh"
            ) || ext in textSuffixes -> Kind.TEXT
            else -> Kind.BINARY_METADATA_ONLY
        }
    }
}
