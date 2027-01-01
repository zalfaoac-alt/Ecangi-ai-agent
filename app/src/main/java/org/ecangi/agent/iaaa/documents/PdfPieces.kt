package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.components.ChartSpec

/** What a PDF shows, in order, before anything is measured or drawn. */
internal sealed interface PdfPiece {
    data class Text(val text: String, val size: Float = BODY, val bold: Boolean = false) : PdfPiece
    data class Table(val data: DocumentTable) : PdfPiece
    data class Chart(val spec: ChartSpec) : PdfPiece

    companion object {
        const val BODY = 12f
        private const val TITLE = 22f
        private const val HEADING = 19f
        private const val SMALL = 9f

        fun of(request: DocumentRequest): List<PdfPiece> = buildList {
            add(Text(request.title, TITLE, true))
            request.blocks.forEach { block ->
                when (block) {
                    is DocumentBlock.Heading -> add(Text(block.text, HEADING - block.level, true))
                    is DocumentBlock.Paragraph -> add(Text(block.text))
                    is DocumentBlock.Bullets -> block.items.forEach { add(Text("• $it")) }
                    is DocumentBlock.Table -> add(Table(block.data))
                    is DocumentBlock.Chart -> {
                        if (block.spec.title.isNotBlank()) add(Text(block.spec.title, bold = true))
                        add(Chart(block.spec))
                        if (block.spec.footnote().isNotEmpty()) add(Text(block.spec.footnote(), SMALL))
                    }
                }
            }
        }

        /** The share of the page each column gets: as its words need, never thinner than a tenth of an even share. */
        fun columns(data: DocumentTable, room: Int): List<Int> {
            val count = data.allRows.first().size
            val needs = (0 until count).map { c -> data.allRows.maxOf { it[c].toString().length }.coerceIn(SHORT, LONG) }
            val shares = needs.map { it.toFloat() / needs.sum() * room }.map { it.toInt() }
            return shares.dropLast(1) + (room - shares.dropLast(1).sum())
        }

        private const val SHORT = 4
        private const val LONG = 40
    }
}
