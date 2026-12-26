package org.ecangi.agent.cleanv2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.components.uprightPicture
import org.ecangi.agent.iaaa.deepmemory.TextIndex
import org.ecangi.agent.iaaa.tools.formats.OfficeFormatAdapter
import org.ecangi.agent.iaaa.tools.formats.PdfFormatAdapter
import org.ecangi.agent.iaaa.tools.formats.TextFormatAdapter
import java.io.File

/**
 * A file as pages to look at: the real pages of a PDF, a picture, the slides, the sheets as tables, a Word document
 * with its headings and tables, or readable pieces of a long text.
 */
internal class FilePages private constructor(private val pages: List<FilePage>, private val source: File? = null) {
    val count: Int get() = pages.size
    val drawn: Boolean get() = source != null
    fun page(number: Int): FilePage = pages.getOrNull(number) ?: FilePage.Words("")
    fun text(page: Int): String = pages.getOrNull(page)?.text.orEmpty()

    /** The picture of one page; the file is opened for this page only, so a long document never fills memory. */
    fun picture(page: Int): Bitmap? = source?.let { drawn(it, page, PAGE_PX) }

    fun find(words: String): List<Int> = found(pages.map { it.text }, words)

    companion object {
        private const val PAGE_PX = 1800
        private const val PIECE = 3000
        private const val MAX_SEARCHED = 300
        private const val MAX_ROWS = 2000
        private val PART = Regex("(?m)^(?=(?:Slide \\d+:|Sheet: ))")
        private val office = OfficeFormatAdapter()
        private val words = TextFormatAdapter()

        private fun drawn(file: File, page: Int, size: Int): Bitmap? =
            if (FilePickerHelper.isImage(file.name)) picture(file, page, size)
            else AndroidPdfPages(file).use { it.renderJpeg(page, size) }.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

        /** IMG-09: a very long picture is read piece by piece, at its own sharpness; its cover shows all of it. */
        private fun picture(file: File, page: Int, size: Int): Bitmap? =
            if (size < PAGE_PX || VisionPicture.size { file.inputStream() }.let { VisionPicture.pieces(it.first, it.second) }
                .size == 1) uprightPicture(file, size) else VisionPicture.piece(file, page)

        /** The first page of a PDF, or the picture itself, small; null for every other file and for a broken one. */
        fun cover(file: File, size: Int): Bitmap? =
            if (FilePickerHelper.isImage(file.name) || AttachmentKinds.ending(file.name) == "pdf")
                runCatching { drawn(file, 0, size) }.getOrNull() else null

        fun canShow(name: String): Boolean = AttachmentKinds.readable(name) &&
            AttachmentKinds.ending(name) != "zip" && !AudioTranscriber.isAudio(name)

        suspend fun of(file: File): FilePages = when (val kind = AttachmentKinds.ending(file.name)) {
            "pdf" -> {
                val count = AndroidPdfPages(file).use { it.count }
                val texts = pdfTexts(file)
                FilePages((0 until count).map { FilePage.Drawn(texts.getOrNull(it).orEmpty()) }, file)
            }
            in AttachmentKinds.PICTURES -> {
                requireNotNull(uprightPicture(file, 1)) { "not a picture" }
                val (width, height) = VisionPicture.size { file.inputStream() }
                FilePages(VisionPicture.pieces(width, height).map { FilePage.Drawn("") }, file)
            }
            "docx" -> FilePages(WordBlocks.pages(WordBlocks.of(office.wordXml(file)), PIECE).map { FilePage.Document(it) })
            "xlsx" -> FilePages(office.workbook(file).map { grid(it.name, it.rows) })
            "csv", "tsv" -> FilePages(listOf(grid("", CsvRows.of(words.extractText(file), MAX_ROWS + 1))))
            "md", "markdown" -> FilePages(pieces(words.extractText(file)).map { FilePage.Markdown(it) })
            else -> {
                val text = if (kind == "pptx") office.extractText(file) else words.extractText(file)
                FilePages(pieces(text).map { FilePage.Words(it) })
            }
        }

        private fun grid(name: String, rows: List<List<String>>) = FilePage.Grid(name, rows.take(MAX_ROWS), rows.size > MAX_ROWS)

        /** A scanned PDF has no words: its pages are still shown, only the search finds nothing. */
        private suspend fun pdfTexts(file: File): List<String> =
            runCatching { PdfFormatAdapter().pageTexts(file, MAX_SEARCHED) }
                .getOrElse { if (it is CancellationException) throw it else emptyList() }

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

/** Opening a file for viewing: still opening, opened, or the exact reason why not. */
internal data class ViewedFile(val pages: FilePages? = null, val problem: ViewProblem? = null) {
    val failed: Boolean get() = problem != null
}

internal suspend fun openForViewing(file: File): ViewedFile = withContext(Dispatchers.IO) {
    when {
        !file.isFile -> ViewedFile(problem = ViewProblem.GONE)
        !FilePages.canShow(file.name) -> ViewedFile(problem = ViewProblem.UNSUPPORTED)
        file.length() == 0L -> ViewedFile(problem = ViewProblem.EMPTY)
        else -> runCatching { FilePages.of(file) }.fold({ pages ->
            val empty = pages.count == 0 || !pages.drawn && (0 until pages.count).all { pages.text(it).isBlank() }
            if (empty) ViewedFile(problem = ViewProblem.EMPTY) else ViewedFile(pages)
        }) { if (it is CancellationException) throw it else ViewedFile(problem = ViewProblem.of(it)) }
    }
}
