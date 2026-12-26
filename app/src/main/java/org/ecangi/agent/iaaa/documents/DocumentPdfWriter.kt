package org.ecangi.agent.iaaa.documents

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import org.ecangi.agent.iaaa.cite.NumberDirection
import java.io.File
import kotlin.math.ceil

/** Android's layout engine handles wrapping and bidi text before drawing it into the PDF. */
internal object DocumentPdfWriter {
    private const val MARGIN = 48
    private const val MAX_PAGES = 200

    fun write(file: File, request: DocumentRequest, checkActive: () -> Unit): Int {
        val pdf = PdfDocument()
        try {
            val pages = Pages(pdf, request.page, checkActive)
            try {
                PdfPiece.of(request).forEach { piece ->
                    checkActive()
                    when (piece) {
                        is PdfPiece.Text -> pages.text(piece)
                        is PdfPiece.Table -> pages.table(piece.data)
                        is PdfPiece.Chart -> pages.chart(piece)
                    }
                }
            } finally {
                pages.finish()
            }
            checkActive()
            file.outputStream().buffered().use(pdf::writeTo)
            return pages.count
        } finally {
            pdf.close()
        }
    }

    /** Fills one page after the other; every page carries its number. */
    private class Pages(private val pdf: PdfDocument, private val paper: PageSetup, private val checkActive: () -> Unit) {
        var count = 0
            private set
        private var page: PdfDocument.Page? = null
        private var y = MARGIN
        private val room = paper.width - 2 * MARGIN
        private val bottom = paper.height - MARGIN

        fun finish() {
            page?.let { open ->
                val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = NUMBER; textAlign = Paint.Align.CENTER }
                open.canvas.drawText(count.toString(), paper.width / 2f, paper.height - MARGIN / 2f, small)
                pdf.finishPage(open)
            }
            page = null
        }

        private fun next(): Canvas {
            finish()
            checkActive()
            require(count < MAX_PAGES) { "تجاوز المستند الحد الأقصى لعدد الصفحات" }
            y = MARGIN
            return pdf.startPage(PdfDocument.PageInfo.Builder(paper.width, paper.height, ++count).create()).also { page = it }.canvas
        }

        /** The page with [height] free on it. */
        private fun place(height: Int): Canvas = page?.canvas?.takeIf { y + height <= bottom } ?: next()

        fun text(text: PdfPiece.Text) {
            val layout = layout(text.text, text.size, text.bold, room)
            var line = 0
            while (line < layout.lineCount) {
                val top = layout.getLineTop(line)
                val canvas = place(layout.getLineBottom(line) - top)
                var after = line + 1
                while (after < layout.lineCount && y + layout.getLineBottom(after) - top <= bottom) after++
                val height = layout.getLineBottom(after - 1) - top
                canvas.window(MARGIN, y, room, height) { translate(0f, -top.toFloat()); layout.draw(this) }
                y += height
                line = after
            }
            y += ceil(text.size / 2).toInt()
        }

        /** Real cells with lines; the header comes again on every page, and Arabic tables start at the right. */
        fun table(data: DocumentTable) {
            val widths = PdfPiece.columns(data, room)
            val rtl = data.allRows.any { row -> row.any { OoxmlDocuments.containsArabic(it.toString()) } }
            val head = data.header.takeIf { it.isNotEmpty() }?.let { cells(it, widths, true) }
            if (head != null) row(head, widths, rtl)
            data.rows.forEach { row ->
                val cells = cells(row, widths, false)
                if (head != null && y + height(cells) > bottom) { next(); row(head, widths, rtl) }
                row(cells, widths, rtl)
            }
            y += PdfPiece.BODY.toInt()
        }

        private fun cells(row: List<Any>, widths: List<Int>, bold: Boolean) =
            row.mapIndexed { c, value -> layout(value.toString(), CELL, bold, (widths[c] - 2 * PADDING).coerceAtLeast(1)) }

        private fun height(cells: List<StaticLayout>) = cells.maxOf { it.height } + 2 * PADDING

        private fun row(cells: List<StaticLayout>, widths: List<Int>, rtl: Boolean) {
            val whole = height(cells)
            var done = 0
            // A cell longer than a page goes on to the next one; nothing of it is cut away.
            while (done < whole) {
                val canvas = place(minOf(whole - done, LINE))
                val part = minOf(whole - done, bottom - y)
                var left = if (rtl) MARGIN + room else MARGIN
                cells.forEachIndexed { c, cell ->
                    if (rtl) left -= widths[c]
                    canvas.drawRect(RectF(left.toFloat(), y.toFloat(), (left + widths[c]).toFloat(), (y + part).toFloat()), BORDER)
                    canvas.window(left + PADDING, y, widths[c] - 2 * PADDING, part) {
                        translate(0f, (PADDING - done).toFloat())
                        cell.draw(this)
                    }
                    if (!rtl) left += widths[c]
                }
                y += part
                done += part
            }
        }

        fun chart(chart: PdfPiece.Chart) {
            val canvas = place(CHART)
            PdfChart(chart.spec, canvas, RectF(MARGIN.toFloat(), y.toFloat(), (MARGIN + room).toFloat(), (y + CHART).toFloat())).draw()
            y += CHART + PdfPiece.BODY.toInt()
        }

        private fun Canvas.window(x: Int, y: Int, width: Int, height: Int, draw: Canvas.() -> Unit) {
            val marker = save()
            clipRect(x, y, x + width, y + height)
            translate(x.toFloat(), y.toFloat())
            draw()
            restoreToCount(marker)
        }

        private fun layout(text: String, size: Float, bold: Boolean, width: Int): StaticLayout {
            val words = if (OoxmlDocuments.containsArabic(text)) NumberDirection.keep(text) else text
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            return StaticLayout.Builder.obtain(words, 0, words.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .setIncludePad(true)
                .build()
        }

        private companion object {
            const val NUMBER = 9f
            const val CELL = 10.5f
            const val PADDING = 5
            const val LINE = 24
            const val CHART = 200
            val BORDER by lazy { Paint().apply { style = Paint.Style.STROKE; color = 0xFF808080.toInt(); strokeWidth = 0.7f } }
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
