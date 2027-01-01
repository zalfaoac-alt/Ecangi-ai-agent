package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.components.ChartSpec

/** One slide as a person sees it: a title, then lines (a bullet keeps its point), then at most one table. */
internal data class Slide(val title: String, val lines: List<Line> = emptyList(), val table: DocumentTable? = null,
                          val chart: ChartSpec? = null) {
    data class Line(val text: String, val bullet: Boolean)
}

/**
 * Cuts the blocks of a request into slides: the document title opens, every heading of level 1 or 2 starts a new
 * slide, a table gets a slide of its own, and too many lines go on under the same title, so no text leaves the slide.
 */
internal object SlidePlan {
    const val MAX_SLIDES = 60
    const val LINES = 8
    const val MAX_LINE = 400
    const val MAX_TITLE = 160
    private const val SPLITS = 2
    private const val TABLE_ROWS = 12
    private const val TABLE_COLUMNS = 8
    /** Letters that fit on one row of the slide at the text size used. */
    private const val ROW = 62

    fun of(request: DocumentRequest): List<Slide> {
        val slides = arrayListOf(Slide(request.title))
        var title = request.title
        var lines = ArrayList<Slide.Line>()
        fun close() {
            pages(lines).forEach { slides += Slide(title, it) }
            lines = ArrayList()
        }
        request.blocks.forEach { block ->
            when (block) {
                is DocumentBlock.Heading -> if (block.level <= SPLITS) { close(); title = block.text }
                    else lines += Slide.Line(block.text, false)
                is DocumentBlock.Paragraph ->
                    lines += block.text.lines().filter { it.isNotBlank() }.map { Slide.Line(it, false) }
                is DocumentBlock.Bullets -> lines += block.items.map { Slide.Line(it, true) }
                is DocumentBlock.Chart -> { close(); slides += Slide(title, chart = block.spec) }
                is DocumentBlock.Table -> { close(); tables(block.data).forEach { slides += Slide(title, table = it) } }
            }
        }
        close()
        check(slides)
        return slides
    }

    /** Lines are counted as the rows they take, so a long sentence leaves less room for others. */
    private fun pages(lines: List<Slide.Line>): List<List<Slide.Line>> {
        val pages = ArrayList<ArrayList<Slide.Line>>()
        var room = 0
        lines.forEach { line ->
            val rows = 1 + (line.text.length - 1).coerceAtLeast(0) / ROW
            if (pages.isEmpty() || rows > room) { pages += ArrayList<Slide.Line>(); room = LINES }
            pages.last() += line
            room -= rows
        }
        return pages
    }

    private fun tables(table: DocumentTable): List<DocumentTable> {
        require(table.allRows.first().size <= TABLE_COLUMNS) { "جدول الشريحة لا يتّسع لأكثر من 8 أعمدة" }
        return table.rows.chunked(TABLE_ROWS).map { DocumentTable(table.header, it) }
            .ifEmpty { listOf(table) }
    }

    private fun check(slides: List<Slide>) {
        require(slides.size in 2..MAX_SLIDES) { "العرض يحتاج بين شريحتين و60 شريحة" }
        require(slides.all { it.title.length <= MAX_TITLE }) { "عنوان الشريحة طويل جدًا" }
        require(slides.all { slide -> slide.lines.all { it.text.length <= MAX_LINE } }) {
            "سطر الشريحة طويل جدًا: قسّمه إلى نقاط قصيرة"
        }
    }
}
