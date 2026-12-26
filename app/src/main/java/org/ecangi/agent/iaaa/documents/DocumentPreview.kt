package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.cleanv2.components.ChartSpec
import org.json.JSONObject

/** The document as a person reads it, for the approval window: every word and cell that will be saved, no code. */
internal object DocumentPreview {
    fun text(arguments: JSONObject): String {
        val request = runCatching { DocumentRequest.parse(arguments) }.getOrElse { return broken() }
        return when (request.format) {
            DocumentFormat.XLSX, DocumentFormat.CSV -> request.sheets.joinToString("\n\n") { sheet ->
                (if (request.sheets.size > 1) sheet.name + "\n" else "") + rows(sheet) +
                    sheet.chart?.let { "\n\n" + chart(it.spec) }.orEmpty()
            }
            DocumentFormat.JSON -> request.content.toString(2)
            DocumentFormat.PPTX -> SlidePlan.of(request).mapIndexed(::slide).joinToString("\n\n")
            else -> request.blocks.joinToString("\n", transform = ::block)
        }.let { words -> if (request.page == PageSetup()) words else paper(request.page) + "\n" + words }
    }

    /** What cannot be made is said in words, never shown as code. */
    private fun broken() = tr("هذا الطلب ناقص أو غير صحيح، ولن يُنشأ به أي ملف.")

    private fun paper(page: PageSetup) = tr("الورق: %s", page.paper.name) +
        if (page.landscape) " · " + tr("بالعرض") else ""

    /** Every change in words: what goes, what comes. */
    fun changes(arguments: JSONObject): String = PictureCopy.words(arguments).ifEmpty { edits(arguments) }

    private fun edits(arguments: JSONObject): String =
        runCatching { DocumentChange.parse(arguments.optJSONArray("edits")) }.getOrElse { return broken() }
            .joinToString("\n") { change ->
                when (change.op) {
                    DocumentChange.REPLACE_TEXT -> tr("«%s» تصبح «%s»", change.find, change.with)
                    DocumentChange.DELETE_PART -> tr("حذف القسم %s", change.part)
                    DocumentChange.REPLACE_PART -> tr("القسم %s يصبح: %s", change.part, piece(change.given))
                    DocumentChange.INSERT_AFTER -> tr("إضافة بعد القسم %s: %s", change.part, piece(change.given))
                    DocumentChange.SET_CELL -> tr("الخلية %s تصبح %s", change.cell, cell(change.given.opt("value")))
                    else -> tr("صف جديد: %s", change.given.optJSONArray("row")?.let { row ->
                        (0 until row.length()).joinToString("  |  ") { cell(row.get(it)) } }.orEmpty())
                }
            }

    private fun cell(value: Any?): String =
        if (value is JSONObject) value.optString("formula") else value?.toString().orEmpty()

    private fun piece(given: JSONObject): String {
        val blocks = org.json.JSONArray().put(given.optJSONObject("block") ?: JSONObject())
        val content = JSONObject().put("blocks", blocks)
        return text(JSONObject().put("format", "md").put("title", "-").put("content", content))
    }

    private fun slide(index: Int, slide: Slide): String = "${index + 1}. ${slide.title}" +
        slide.lines.joinToString("") { "\n" + (if (it.bullet) "• " else "") + it.text } +
        slide.table?.let { "\n" + rows(it) }.orEmpty() + slide.chart?.let { "\n" + chart(it) }.orEmpty()

    private fun block(block: DocumentBlock): String = when (block) {
        is DocumentBlock.Heading -> "\n" + block.text
        is DocumentBlock.Paragraph -> block.text
        is DocumentBlock.Bullets -> block.items.joinToString("\n") { "• $it" }
        is DocumentBlock.Table -> rows(block.data)
        is DocumentBlock.Chart -> chart(block.spec)
    }

    private fun chart(spec: ChartSpec): String =
        (listOf(tr("رسم بياني") + ": " + spec.title) + spec.rows() + spec.footnote()).filter { it.isNotBlank() }.joinToString("\n")

    private fun rows(table: DocumentTable): String = table.allRows.joinToString("\n") { row ->
        row.joinToString("  |  ") { if (it is SheetFormula) "${it.shown} (=${it.text})" else it.toString() }
    }
}
