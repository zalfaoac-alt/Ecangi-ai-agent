package org.ecangi.agent.iaaa.documents

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import java.io.File
import kotlin.math.ceil

/** Android's layout engine handles wrapping and bidi text before drawing it into the PDF. */
internal object DocumentPdfWriter {
    private const val WIDTH = 595
    private const val HEIGHT = 842
    private const val MARGIN = 48
    private const val MAX_PAGES = 200

    data class Paragraph(val text: String, val size: Float = 12f, val bold: Boolean = false)

    fun paragraphs(request: DocumentRequest): List<Paragraph> = buildList {
        add(Paragraph(request.title, 22f, true))
        request.blocks.forEach { block ->
            when (block) {
                is DocumentBlock.Heading -> add(Paragraph(block.text, 19f - block.level, true))
                is DocumentBlock.Paragraph -> add(Paragraph(block.text))
                is DocumentBlock.Bullets -> block.items.forEach { add(Paragraph("• $it")) }
                is DocumentBlock.Table -> block.data.allRows.forEachIndexed { index, row ->
                    add(Paragraph(row.joinToString("   |   "), bold = index == 0 && block.data.header.isNotEmpty()))
                }
            }
        }
    }

    fun write(file: File, request: DocumentRequest, checkActive: () -> Unit): Int {
        val pdf = PdfDocument()
        try {
            return render(pdf, file, request, checkActive)
        } finally {
            pdf.close()
        }
    }

    private fun render(pdf: PdfDocument, file: File, request: DocumentRequest, checkActive: () -> Unit): Int {
        var page: PdfDocument.Page? = null
        var count = 0
        var y = MARGIN

        fun finish() {
            page?.let(pdf::finishPage)
            page = null
        }

        fun newPage(): PdfDocument.Page {
            finish()
            checkActive()
            require(count < MAX_PAGES) { "تجاوز المستند الحد الأقصى لعدد الصفحات" }
            y = MARGIN
            return pdf.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, ++count).create()).also { page = it }
        }

        try {
            for (paragraph in paragraphs(request)) {
                checkActive()
                val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = paragraph.size
                    typeface = if (paragraph.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                }
                val layout = StaticLayout.Builder.obtain(paragraph.text, 0, paragraph.text.length, paint, WIDTH - 2 * MARGIN)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                    .setIncludePad(true)
                    .build()
                var line = 0
                while (line < layout.lineCount) {
                    val top = layout.getLineTop(line)
                    var target = page ?: newPage()
                    if (y + layout.getLineBottom(line) - top > HEIGHT - MARGIN) {
                        target = newPage()
                    }
                    var next = line + 1
                    while (next < layout.lineCount && y + layout.getLineBottom(next) - top <= HEIGHT - MARGIN) next++
                    val height = layout.getLineBottom(next - 1) - top
                    target.canvas.apply {
                        val marker = save()
                        clipRect(MARGIN, y, WIDTH - MARGIN, y + height)
                        translate(MARGIN.toFloat(), (y - top).toFloat())
                        layout.draw(this)
                        restoreToCount(marker)
                    }
                    y += height
                    line = next
                }
                y += ceil(paragraph.size / 2).toInt()
            }
        } finally {
            finish()
        }
        checkActive()
        file.outputStream().buffered().use(pdf::writeTo)
        return count
    }

    fun pageCount(file: File): Int = openRenderer(file).use { it.pageCount }

    /**
     * Check the visible content of our own authored PDF against a fresh reference from the request.
     * Pixel equality at a fixed resolution is not semantic proof of the user's original goal.
     * The reference stays outside the shareable authored directory. No OCR or network access.
     */
    fun verifyVisibleContent(file: File, request: DocumentRequest, privateDir: File, checkActive: () -> Unit) {
        checkActive()
        val reference = File.createTempFile(".pending-reference-", ".tmp", privateDir)
        try {
            val expectedPages = write(reference, request, checkActive)
            require(reference.length() in 1..20L * 1024 * 1024) { "حجم مرجع PDF غير صالح" }
            openRenderer(reference).use { expected ->
                openRenderer(file).use { actual ->
                    require(expectedPages in 1..MAX_PAGES && expected.pageCount == expectedPages &&
                        actual.pageCount == expectedPages) { "عدد صفحات PDF لا يطابق الطلب" }
                    // Reuse two bounded A4 buffers instead of retaining one bitmap per page.
                    val expectedBitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
                    try {
                        val actualBitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
                        try {
                            for (index in 0 until expectedPages) {
                                checkActive()
                                renderForComparison(expected, index, expectedBitmap)
                                checkActive()
                                renderForComparison(actual, index, actualBitmap)
                                require(actualBitmap.sameAs(expectedBitmap)) {
                                    "محتوى صفحة PDF لا يطابق الطلب: ${index + 1}"
                                }
                            }
                        } finally {
                            actualBitmap.recycle()
                        }
                    } finally {
                        expectedBitmap.recycle()
                    }
                }
            }
            checkActive()
        } finally {
            reference.delete()
        }
    }

    private fun renderForComparison(renderer: PdfRenderer, index: Int, bitmap: Bitmap) {
        renderer.openPage(index).use { page ->
            require(page.width == WIDTH && page.height == HEIGHT) { "أبعاد صفحة PDF لا تطابق الطلب" }
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
        }
    }

    private fun openRenderer(file: File): PdfRenderer {
        // PdfRenderer owns the descriptor after construction succeeds.
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return try {
            PdfRenderer(descriptor)
        } catch (e: Exception) {
            descriptor.close()
            throw e
        }
    }
}
