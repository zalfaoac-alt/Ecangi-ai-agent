package org.ecangi.agent.iaaa.tools.formats

import java.io.File
import java.nio.charset.Charset

/** Plain text of every kind. Files older than Unicode (Arabic or French Windows) are read with their real letters. */
class TextFormatAdapter : FileFormatAdapter {
    override fun supports(file: File): Boolean = file.extension.lowercase() in EXTENSIONS

    override suspend fun extractText(file: File): String {
        require(file.exists()) { "file not found: ${file.name}" }
        val bytes = file.inputStream().use { from ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER)
            generateSequence { from.read(buffer).takeIf { it >= 0 && out.size() < MAX_BYTES } }.forEach { out.write(buffer, 0, it) }
            out.toByteArray()
        }
        val text = decode(bytes)
        return if (bytes.size >= file.length()) text
            else text + "\n[Only the first ${bytes.size} of ${file.length()} bytes were read. Tell the owner.]"
    }

    companion object {
        val EXTENSIONS = setOf("txt", "md", "markdown", "log", "csv", "tsv", "json", "xml", "html", "htm", "yaml", "yml",
            "ini", "toml", "conf", "properties", "srt", "vtt", "ics", "vcf", "eml",
            "py", "kt", "java", "js", "ts", "css", "sql", "sh")
        internal const val MAX_BYTES = 5 * 1024 * 1024
        private const val BUFFER = 16 * 1024
        private const val BYTE_ORDER_MARK = '\uFEFF'
        private const val REPLACED = '\uFFFD'
        /** One damaged letter among this many does not make a Unicode text an old Windows one. */
        private const val FEW = 20

        private fun marked(bytes: ByteArray, first: Int, second: Int) =
            bytes.size >= 2 && bytes[0] == first.toByte() && bytes[1] == second.toByte()

        /** Pure: zero bytes are never in a text, except in UTF-16, which says so at its beginning. */
        fun looksLikeText(head: ByteArray): Boolean =
            head.none { it == 0.toByte() } || marked(head, 0xFF, 0xFE) || marked(head, 0xFE, 0xFF)

        fun decode(bytes: ByteArray): String {
            if (marked(bytes, 0xFF, 0xFE) || marked(bytes, 0xFE, 0xFF)) return String(bytes, Charsets.UTF_16)
            val unicode = String(bytes, Charsets.UTF_8)
            val broken = unicode.count { it == REPLACED }
            val good = unicode.count { it.code > 127 && it != REPLACED }
            return (if (broken * FEW <= good) unicode else windows(bytes)).removePrefix(BYTE_ORDER_MARK.toString())
        }

        /**
         * Arabic Windows text stands in runs of high bytes; in a French one each accented letter is alone between
         * plain letters.
         */
        private fun windows(bytes: ByteArray): String {
            fun high(at: Int) = at in bytes.indices && bytes[at] < 0
            // Counted in place: a list of the positions would take twenty times the file from a phone's memory.
            var all = 0
            var together = 0
            for (at in bytes.indices) if (high(at)) {
                all++
                if (high(at - 1) || high(at + 1)) together++
            }
            return String(bytes, Charset.forName(if (together * 2 > all) "windows-1256" else "windows-1252"))
        }
    }
}
