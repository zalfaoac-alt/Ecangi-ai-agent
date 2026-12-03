package org.ecangi.agent.iaaa.documents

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
                    val section = if (line == 0 && next == layout.lineCount) layout else {
                        // Draw only the lines placed on this page. Drawing a clipped full paragraph leaks
                        // off-page text into the PDF stream and makes an independent read-back see repeats.
                        val direction = if (layout.getParagraphDirection(line) < 0)
                            TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR
                        val visible = paragraph.text.substring(layout.getLineStart(line), layout.getLineEnd(next - 1))
                            .trimEnd('\r', '\n')
                        StaticLayout.Builder.obtain(visible, 0, visible.length, paint, WIDTH - 2 * MARGIN)
                            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setTextDirection(direction)
                            .setIncludePad(false).build()
                    }
                    target.canvas.apply {
                        val marker = save()
                        clipRect(MARGIN, y, WIDTH - MARGIN, y + height)
                        translate(MARGIN.toFloat(), y.toFloat())
                        section.draw(this)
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

    fun readText(context: android.content.Context, file: File): List<String> {
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context.applicationContext)
        return com.tom_roush.pdfbox.pdmodel.PDDocument.load(file).use { document ->
            listOf(true, false).map { spatial ->
                com.tom_roush.pdfbox.text.PDFTextStripper().apply { sortByPosition = spatial }.getText(document)
            }.distinct()
        }
    }

    fun pageCount(file: File): Int {
        // PdfRenderer owns the descriptor after construction succeeds.
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (e: Exception) {
            descriptor.close()
            throw e
        }
        return renderer.use { it.pageCount }
    }
}
