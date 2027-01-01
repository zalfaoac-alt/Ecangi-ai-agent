package org.ecangi.agent.iaaa

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.tools.formats.PdfFormatAdapter

/**
 * The words of a PDF that stands on the web: reports, laws and official figures mostly do. Every page is read, in
 * reading order; a scanned one has no words and says so. The bytes are untrusted, like any page.
 */
internal object WebPdf {
    const val TYPE = "application/pdf"

    /** null when the file cannot be read (damaged, or behind a password). */
    fun text(bytes: ByteArray, read: (File) -> List<String> = ::pages): String? {
        val file = ScratchCopies.create("web", ".pdf")
        return try {
            file.writeBytes(bytes)
            val pages = read(file).map { it.trim() }
            val scanned = pages.indices.filter { pages[it].isEmpty() }.map { it + 1 }
            pages.filter { it.isNotEmpty() }.joinToString("\n\n").ifEmpty { null }?.let { words ->
                words + if (scanned.isEmpty()) "" else "\n\n[Pages without readable words: ${scanned.joinToString(", ")}]"
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null } finally { file.delete() }
    }

    private fun pages(file: File) = runBlocking { PdfFormatAdapter().pageTexts(file, Int.MAX_VALUE) }
}
