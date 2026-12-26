package org.ecangi.agent.iaaa.documents

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.TextIndex
import org.ecangi.agent.iaaa.tools.formats.PdfFormatAdapter
import java.io.File

/**
 * ART-11: how many of the asked words can be read again in the written PDF. A PDF keeps shapes, not sentences, so this
 * is told as a number to the model; it is no proof that the whole content is right.
 */
internal object PdfWords {
    private const val PAGES = 200
    private val WORD = Regex("[\\p{L}\\p{N}]{2,}")

    fun read(file: File): String =
        runCatching { runBlocking { PdfFormatAdapter().pageTexts(file, PAGES).joinToString("\n") } }.getOrDefault("")

    fun check(request: DocumentRequest, written: String): String {
        val asked = PdfPiece.of(request).flatMap { piece ->
            when (piece) {
                is PdfPiece.Text -> words(piece.text)
                is PdfPiece.Table -> piece.data.allRows.flatten().flatMap { words(it.toString()) }
                is PdfPiece.Chart -> emptyList()   // its labels may be shortened to fit under the bars
            }
        }.toSet()
        val found = words(written).toSet()
        return "PDF words read again: ${asked.count { it in found }} of ${asked.size}"
    }

    private fun words(text: String) = WORD.findAll(TextIndex.normalize(text)).map { it.value }.toList()
}
