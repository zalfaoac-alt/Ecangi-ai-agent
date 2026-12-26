package org.ecangi.agent.cleanv2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.deepmemory.TextIndex
import org.ecangi.agent.iaaa.tools.formats.FileFormatAdapter
import org.ecangi.agent.iaaa.tools.formats.OfficeFormatAdapter
import org.ecangi.agent.iaaa.tools.formats.TextFormatAdapter
import java.io.File

/** A file as pages to look at: the real pages of a PDF, the slides, the sheets, or readable pieces of a long text. */
internal class FilePages private constructor(val count: Int, private val texts: List<String>, private val pdf: File?) {
    val drawn: Boolean get() = pdf != null
    fun text(page: Int): String = texts.getOrNull(page).orEmpty()

    /** The picture of one PDF page; the file is opened for this page only, so a long document never fills memory. */
    fun picture(page: Int): Bitmap? = pdf?.let { file ->
        AndroidPdfPages(file).use { it.renderJpeg(page, PAGE_PX) }.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }

    fun find(words: String): List<Int> = found(texts, words)

    companion object {
        private const val PAGE_PX = 1800
        private const val PIECE = 3000
        private const val MAX_SEARCHED = 300
        private val PART = Regex("(?m)^(?=(?:Slide \\d+:|Sheet: ))")
        private val readers: List<FileFormatAdapter> = listOf(TextFormatAdapter(), OfficeFormatAdapter())

        fun canShow(name: String): Boolean =
            File(name).let { file -> file.extension.lowercase() == "pdf" || readers.any { it.supports(file) } }

        suspend fun of(file: File): FilePages = if (file.extension.lowercase() == "pdf") {
            val count = AndroidPdfPages(file).use { it.count }
            FilePages(count, pdfTexts(file), file)
        } else {
            val text = readers.first { it.supports(file) }.extractText(file)
            pieces(text).let { FilePages(it.size, it, null) }
        }

        /** A scanned PDF has no words: its pages are still shown, only the search finds nothing. */
        private suspend fun pdfTexts(file: File): List<String> = runCatching {
            PDDocument.load(file).use { document ->
                (1..minOf(document.numberOfPages, MAX_SEARCHED)).map { number ->
                    currentCoroutineContext().ensureActive()
                    PDFTextStripper().apply { startPage = number; endPage = number }.getText(document)
                }
            }
        }.getOrElse { if (it is CancellationException) throw it else emptyList() }

        /** Slides and sheets keep their own page; other text is cut at line ends. */
        internal fun pieces(text: String): List<String> {
            val parts = text.split(PART).filter { it.isNotBlank() }
            if (parts.size > 1) return parts.map { it.trim() }
            val pages = ArrayList<StringBuilder>()
            text.lineSequence().forEach { line ->
                val full = pages.lastOrNull()?.let { it.isNotEmpty() && it.length + line.length > PIECE } ?: true
                if (full) pages += StringBuilder()
                pages.last().append(line).append('\n')
            }
            return pages.map { it.toString().trimEnd() }.ifEmpty { listOf("") }
        }

        internal fun found(texts: List<String>, words: String): List<Int> {
            val wanted = TextIndex.normalize(words.trim())
            return if (wanted.isEmpty()) emptyList()
                else texts.indices.filter { TextIndex.normalize(texts[it]).contains(wanted) }
        }
    }
}

/** Opening a file for viewing: still opening, opened, or not possible. */
internal data class ViewedFile(val pages: FilePages? = null, val failed: Boolean = false)

internal suspend fun openForViewing(file: File): ViewedFile = withContext(Dispatchers.IO) {
    runCatching { ViewedFile(FilePages.of(file)) }.getOrElse {
        if (it is CancellationException) throw it else ViewedFile(failed = true)
    }
}
