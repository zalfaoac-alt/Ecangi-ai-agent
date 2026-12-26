package org.ecangi.agent.iaaa.documents

import org.json.JSONObject

/** The document as a person reads it, for the approval window: every word and cell that will be saved, no code. */
internal object DocumentPreview {
    fun text(arguments: JSONObject): String {
        val request = runCatching { DocumentRequest.parse(arguments) }.getOrNull()
            ?: return arguments.optJSONObject("content")?.toString(2).orEmpty()
        return when (request.format) {
            DocumentFormat.XLSX, DocumentFormat.CSV -> request.sheets.joinToString("\n\n") { sheet ->
                (if (request.sheets.size > 1) sheet.name + "\n" else "") + rows(sheet)
            }
            DocumentFormat.JSON -> request.content.toString(2)
            DocumentFormat.PPTX -> SlidePlan.of(request).mapIndexed(::slide).joinToString("\n\n")
            else -> request.blocks.joinToString("\n", transform = ::block)
        }
    }

    private fun slide(index: Int, slide: Slide): String = "${index + 1}. ${slide.title}" +
        slide.lines.joinToString("") { "\n" + (if (it.bullet) "• " else "") + it.text } +
        slide.table?.let { "\n" + rows(it) }.orEmpty()

    private fun block(block: DocumentBlock): String = when (block) {
        is DocumentBlock.Heading -> "\n" + block.text
        is DocumentBlock.Paragraph -> block.text
        is DocumentBlock.Bullets -> block.items.joinToString("\n") { "• $it" }
        is DocumentBlock.Table -> rows(block.data)
    }

    private fun rows(table: DocumentTable): String = table.allRows.joinToString("\n") { row ->
        row.joinToString("  |  ") { if (it is SheetFormula) "${it.shown} (=${it.text})" else it.toString() }
    }
}
