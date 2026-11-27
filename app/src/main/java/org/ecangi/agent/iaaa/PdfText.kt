package org.ecangi.agent.iaaa

import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import java.io.File

/**
 * Turns the agent's text (headings "#", bullets "-", **bold** markers dropped) into an A4 PDF with Android's own
 * PdfDocument: no library, Arabic shaped and laid out right to left, English/French left to right, page breaks
 * between lines. Used for CVs, letters and reports the owner wants to send.
 */
object PdfText {
    enum class Style { TITLE, HEADING, BODY, BULLET }
    data class Block(val text: String, val style: Style)

    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN = 50

    /** Pure: the document's blocks, in order. */
    fun blocks(markdown: String): List<Block> = markdown.lines().mapNotNull { raw ->
        val line = raw.trim().replace("**", "").replace("__", "")
        when {
            line.isEmpty() || line.all { it == '-' || it == '—' || it == '=' } -> null
            line.startsWith("# ") -> Block(line.removePrefix("# ").trim(), Style.TITLE)
            line.startsWith("#") -> Block(line.trimStart('#').trim(), Style.HEADING)
            line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ") -> Block("• " + line.drop(2).trim(), Style.BULLET)
            else -> Block(line, Style.BODY)
        }
    }

    fun write(markdown: String, target: File) {
        val doc = PdfDocument()
        var pageNo = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
        var y = MARGIN.toFloat()
        val width = PAGE_W - 2 * MARGIN
        try {
            blocks(markdown).forEach { block ->
                val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                    textSize = when (block.style) { Style.TITLE -> 20f; Style.HEADING -> 14f; else -> 11f }
                    typeface = if (block.style == Style.BODY || block.style == Style.BULLET) Typeface.DEFAULT else Typeface.DEFAULT_BOLD
                }
                val layout = StaticLayout.Builder.obtain(block.text, 0, block.text.length, paint, width)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                    .setLineSpacing(0f, 1.15f).build()
                if (block.style == Style.HEADING) y += 8f
                for (i in 0 until layout.lineCount) {
                    val h = (layout.getLineBottom(i) - layout.getLineTop(i)).toFloat()
                    if (y + h > PAGE_H - MARGIN) {
                        doc.finishPage(page)
                        page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, ++pageNo).create())
                        y = MARGIN.toFloat()
                    }
                    val canvas = page.canvas
                    canvas.save()
                    canvas.translate(MARGIN.toFloat(), y - layout.getLineTop(i))
                    canvas.clipRect(0f, layout.getLineTop(i).toFloat(), width.toFloat(), layout.getLineBottom(i).toFloat())
                    layout.draw(canvas)
                    canvas.restore()
                    y += h
                }
                y += if (block.style == Style.TITLE) 10f else 4f
            }
            doc.finishPage(page)
            target.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }
}
