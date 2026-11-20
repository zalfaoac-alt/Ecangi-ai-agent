package org.ecangi.agent.iaaa.tools.formats

import java.io.File

class TextFormatAdapter : FileFormatAdapter {
    private val extensions = setOf(
        "txt", "md", "markdown", "log", "csv", "tsv",
        "json", "xml", "html", "htm", "yaml", "yml", "ini", "toml"
    )
    private val maxBytes = 5L * 1024 * 1024

    override fun supports(file: File): Boolean =
        file.extension.lowercase() in extensions

    override suspend fun extractText(file: File): String {
        require(file.exists()) { "file not found: ${file.name}" }
        require(file.length() <= maxBytes) {
            "file too large (max 5MB): ${file.length()} bytes"
        }
        return file.readText()
    }
}
