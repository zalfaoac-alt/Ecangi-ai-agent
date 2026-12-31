package org.ecangi.agent.iaaa.tools.formats

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageTree
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.tools.PdfOcrRequest
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.Writer

class PdfFormatAdapter : FileFormatAdapter {
    override fun supports(file: File): Boolean = file.extension.equals("pdf", ignoreCase = true)

    override suspend fun extractText(file: File): String = inspect(file, null).let {
        it.text + partialNote(it.total, MAX_PAGES)
    }

    internal data class Reading(
        val text: String,
        val total: Int,
        val local: List<Int>,
        val scanned: List<Int>,
        val unread: List<Int>,
        val truncated: Boolean,
        val visionStatus: String?,
        /** Pages up to here were looked at in this reading; [next] is where the next one goes on, if any. */
        val examined: Int = minOf(total, MAX_PAGES),
        val next: Int? = (examined + 1).takeIf { examined < total }
    ) {
        fun coverage(): JSONObject = JSONObject().put("total_pages", total)
            .put("text_pages", JSONArray(local)).put("ocr_pages", JSONArray(scanned))
            .put("unread_pages", JSONArray(unread))
            .put("text_truncated", truncated)
            .also {
                if (visionStatus != null) it.put("ocr_status", visionStatus)
                if (examined < total) it.put("unread_after_page", examined)
                if (next != null) it.put("next_page", next)
            }
    }

    /** The words of each page in reading order, for searching inside a shown PDF; a scanned page is empty. */
    internal suspend fun pageTexts(file: File, max: Int): List<String> = PDDocument.load(file).use { document ->
        (0 until minOf(document.numberOfPages, max)).map { index ->
            currentCoroutineContext().ensureActive()
            PageText().also { SinglePageText(document.getPage(index)).writeText(document, it) }.text.toString()
        }
    }

    /** PRV-08: every page from [from] on, handed over as it is read; null for a page whose words cannot be read whole. */
    internal suspend fun pageWords(file: File, from: Int, each: (Int, String?) -> Unit) = PDDocument.load(file).use { document ->
        for (index in from until document.numberOfPages) {
            currentCoroutineContext().ensureActive()
            val page = PageText()
            val read = runCatching { SinglePageText(document.getPage(index)).writeText(document, page) }.isSuccess
            each(index, if (read && !page.truncated) page.text.toString() else null)
        }
    }

    internal suspend fun inspect(file: File, ocr: (suspend (Int, Int) -> String?)?, startPage: Int = 1): Reading {
        require(file.isFile) { "file not found: ${file.name}" }
        require(file.length() <= MAX_BYTES) { "file too large (max 20MB): ${file.length()} bytes" }
        val local = mutableListOf<Int>()
        val scanned = mutableListOf<Int>()
        val unread = mutableListOf<Int>()
        val text = StringBuilder()
        var truncated = false
        var examined = 0
        var cut: Int? = null
        var attempts = 0
        var visionStatus: String? = null
        val total = PDDocument.load(file).use { document ->
            val count = document.numberOfPages
            require(startPage in 1..maxOf(1, count)) { "start_page is outside this file of $count pages" }
            for (index in startPage - 1 until minOf(count, startPage - 1 + MAX_PAGES)) {
                if (cut != null) break   // no room left: the pages from here on are not read, and are not said to be
                currentCoroutineContext().ensureActive()
                val number = index + 1
                examined = number
                val page = PageText()
                SinglePageText(document.getPage(index)).writeText(document, page)
                val localText = page.text.toString()
                val content = when {
                    localText.isNotBlank() -> localText.also { local += number; truncated = truncated || page.truncated }
                    ocr == null -> null.also { visionStatus = "owner_read_request_required" }
                    visionStatus == "unavailable" || visionStatus == "approval_required_or_denied" -> null
                    attempts >= PdfOcrRequest.Budget.MAX_PAGES -> null.also { visionStatus = "page_limit" }
                    else -> {
                        attempts++
                        try {
                            val observation = ocr(number, count)
                            if (observation == null) visionStatus = "page_limit"
                            observation?.trim()?.takeIf { it.isNotBlank() }?.also { scanned += number }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: org.ecangi.agent.iaaa.tools.PdfVisionConsent.Withheld) {
                            visionStatus = "approval_required_or_denied"
                            null
                        } catch (_: Exception) {
                            visionStatus = "unavailable"
                            null
                        }
                    }
                }
                if (content == null) unread += number
                else {
                    val label = if (number in scanned) "Page $number / OCR (unverified)" else "Page $number"
                    val section = "\n[$label]\n$content"
                    val room = TEXT_LIMIT - text.length
                    if (section.length > room) { truncated = true; cut = number }
                    text.append(section.take(room))
                }
            }
            count
        }
        return Reading(text.toString().trim(), total, local, scanned, unread, truncated, visionStatus,
            examined, cut?.takeIf { it > startPage } ?: (examined + 1).takeIf { examined < total })
    }

    /**
     * Process just the selected page using PDFBox's page-level API instead of traversing the tree per page. Words are
     * collected per line and written in reading order (see [BidiVisual]); PDFBox itself only reverses letters.
     */
    private class SinglePageText(private val page: PDPage) : PDFTextStripper() {
        private val line = ArrayList<String>()

        init {
            startPage = 0
            // Glyph runs may come in drawing order: position decides where a word sits in its line.
            sortByPosition = true
        }
        override fun processPages(pages: PDPageTree) {
            if (page.hasContents()) processPage(page)
        }
        override fun writeString(text: String, textPositions: List<TextPosition>) {
            line += BidiVisual.word(textPositions.map { it.unicode })
        }
        override fun writeWordSeparator() = Unit
        private fun flushLine() {
            if (line.isEmpty()) return
            output.write(BidiVisual.line(line))
            line.clear()
        }
        override fun writeLineSeparator() { flushLine(); super.writeLineSeparator() }
        override fun writeParagraphSeparator() { flushLine(); super.writeParagraphSeparator() }
        override fun writeParagraphEnd() { flushLine(); super.writeParagraphEnd() }
        override fun writePageEnd() { flushLine(); super.writePageEnd() }
    }

    private class PageText : Writer() {
        val text = StringBuilder()
        var truncated = false
        override fun write(buffer: CharArray, offset: Int, count: Int) {
            val available = minOf(count, TEXT_LIMIT - text.length)
            text.append(buffer, offset, available)
            if (available < count) truncated = true
        }
        override fun flush() = Unit
        override fun close() = Unit
    }

    companion object {
        private const val MAX_BYTES = 20L * 1024 * 1024
        private const val MAX_PAGES = 50
        private const val TEXT_LIMIT = 100_000

        /** Audit PDF-02: retain the existing disclosure when some pages were beyond the text limit. */
        internal fun partialNote(total: Int, read: Int): String =
            if (total <= read) "" else "\n\n[Only pages 1–$read of $total were read. Tell the owner the rest was not read.]"
    }
}
