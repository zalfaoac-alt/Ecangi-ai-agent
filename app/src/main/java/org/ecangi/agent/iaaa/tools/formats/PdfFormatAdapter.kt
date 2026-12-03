package org.ecangi.agent.iaaa.tools.formats

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageTree
import com.tom_roush.pdfbox.text.PDFTextStripper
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
        val startPage: Int,
        val examinedThroughPage: Int,
        val firstTextCutPage: Int?
    ) {
        fun coverage(): JSONObject = JSONObject().put("total_pages", total)
            .put("text_pages", JSONArray(local)).put("ocr_pages", JSONArray(scanned))
            .put("unread_pages", JSONArray(unread))
            .put("text_truncated", truncated)
            .also {
                if (visionStatus != null) it.put("ocr_status", visionStatus)
                if (visionStatus == null) it.put("ocr_status", if (scanned.isEmpty()) "not_needed" else "unverified")
                it.put("start_page", startPage).put("examined_through_page", examinedThroughPage)
                if (startPage > 1) it.put("unread_before_page", startPage)
                if (total > examinedThroughPage) it.put("unread_after_page", examinedThroughPage)
                if (firstTextCutPage != null) it.put("first_text_cut_page", firstTextCutPage)
                val next = firstTextCutPage?.takeIf { page -> page > startPage }
                    ?: (examinedThroughPage + 1).takeIf { page -> page <= total }
                if (next != null) it.put("next_page", next)
            }
    }

    internal suspend fun inspect(file: File, ocr: (suspend (Int) -> String?)?, startPage: Int = 1): Reading {
        require(file.isFile) { "file not found: ${file.name}" }
        require(file.length() <= MAX_BYTES) { "file too large (max 20MB): ${file.length()} bytes" }
        val local = mutableListOf<Int>()
        val scanned = mutableListOf<Int>()
        val unread = mutableListOf<Int>()
        val text = StringBuilder()
        var truncated = false
        var firstTextCutPage: Int? = null
        var examined = startPage - 1
        var attempts = 0
        var visionStatus: String? = null
        val total = PDDocument.load(file).use { document ->
            val count = document.numberOfPages
            require(startPage in 1..maxOf(1, count)) { "start_page out of range" }
            for (index in startPage - 1 until minOf(count, startPage - 1 + MAX_PAGES)) {
                currentCoroutineContext().ensureActive()
                val number = index + 1
                examined = number
                val page = PageText()
                SinglePageText(document.getPage(index)).writeText(document, page)
                val localText = page.text.toString()
                val content = when {
                    localText.isNotBlank() -> localText.also { local += number; truncated = truncated || page.truncated }
                    ocr == null -> null.also { visionStatus = "owner_read_request_required" }
                    visionStatus == "unavailable" -> null
                    attempts >= PdfOcrRequest.Budget.MAX_PAGES -> null.also { visionStatus = "page_limit" }
                    else -> {
                        attempts++
                        try {
                            val observation = ocr(number)
                            if (observation == null) visionStatus = "page_limit"
                            observation?.trim()?.takeIf { it.isNotBlank() }?.also { scanned += number }
                        } catch (e: CancellationException) {
                            throw e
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
                    if (section.length > room || page.truncated) {
                        truncated = true
                        if (firstTextCutPage == null) firstTextCutPage = number
                    }
                    text.append(section.take(room))
                    if (truncated && text.length >= TEXT_LIMIT) break
                }
            }
            count
        }
        return Reading(text.toString().trim(), total, local, scanned, unread, truncated, visionStatus, startPage, examined, firstTextCutPage)
    }

    /** Process just the selected page using PDFBox's page-level API instead of traversing the tree per page. */
    private class SinglePageText(private val page: PDPage) : PDFTextStripper() {
        init { startPage = 0 }
        override fun processPages(pages: PDPageTree) {
            if (page.hasContents()) processPage(page)
        }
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
