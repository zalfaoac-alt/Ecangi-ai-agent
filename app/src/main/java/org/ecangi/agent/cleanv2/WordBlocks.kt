package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.tools.formats.OfficeFormatAdapter

/** Reads the headings, lists, tables and paragraphs of a Word document, in their order (one pass over the XML). */
internal object WordBlocks {
    private val PIECE = Regex("<w:t(?:\\s[^>]*)?>([^<]*)</w:t>|<w:pStyle\\s[^>]*?w:val=\"([^\"]*)\"|" +
        "<w:(?:numPr|tab|br|tbl|tr|tc|p)(?=[\\s>/])|</w:(?:p|tc|tr|tbl)>")
    private val HEADING = Regex("(?i)(?:heading|titre|berschrift)\\s?(\\d)|\\b(title|titel)\\b")

    fun of(xml: String): List<WordBlock> = Reading().apply { PIECE.findAll(xml).forEach(::take) }.blocks

    /** Pages of a readable length; a block is never cut. */
    fun pages(blocks: List<WordBlock>, length: Int): List<List<WordBlock>> {
        val pages = ArrayList<MutableList<WordBlock>>()
        var room = 0
        blocks.forEach { block ->
            if (pages.isEmpty() || block.text.length > room) { pages += ArrayList<WordBlock>(); room = length }
            pages.last() += block
            room -= block.text.length
        }
        return pages
    }

    private class Reading {
        val blocks = ArrayList<WordBlock>()
        private val words = StringBuilder()
        private var level = 0
        private var listed = false
        /** Tables may stand inside tables; the inner one is read as part of its cell. */
        private var depth = 0
        private var rows = ArrayList<MutableList<String>>()

        fun take(piece: MatchResult) {
            val (text, style) = piece.destructured
            when {
                piece.value.startsWith("<w:t>") || piece.value.startsWith("<w:t ") -> words.append(OfficeFormatAdapter.unescape(text))
                style.isNotEmpty() -> level = headingLevel(style)
                else -> mark(piece.value)
            }
        }

        private fun mark(tag: String) = when (tag) {
            "<w:numPr" -> listed = true
            "<w:tab" -> { words.append('\t'); Unit }
            "<w:br" -> { words.append('\n'); Unit }
            "<w:tbl" -> {
                if (depth++ == 0) rows = ArrayList()
                Unit
            }
            "<w:tr" -> inTable { rows += ArrayList<String>() }
            "<w:tc" -> inTable { words.setLength(0) }
            "</w:tc>" -> inTable { rows.lastOrNull()?.add(spoken()) }
            "</w:tbl>" -> closeTable()
            "</w:p>" -> closeParagraph()
            else -> Unit
        }

        private fun inTable(step: () -> Unit) { if (depth == 1) step() }

        private fun closeTable() {
            depth = maxOf(0, depth - 1)
            val filled = rows.filter { row -> row.any { it.isNotEmpty() } }
            if (depth == 0 && filled.isNotEmpty()) blocks += WordBlock.Table(filled)
        }

        private fun closeParagraph() {
            if (depth > 0) { words.append('\n'); return }
            val text = spoken()
            if (text.isNotEmpty()) blocks += when {
                level > 0 -> WordBlock.Heading(level, text)
                listed -> WordBlock.Item(text)
                else -> WordBlock.Paragraph(text)
            }
            level = 0
            listed = false
        }

        private fun spoken(): String = words.toString().trim().also { words.setLength(0) }

        private fun headingLevel(style: String): Int = HEADING.find(style)?.let { it.groupValues[1].toIntOrNull() ?: 1 } ?: 0
    }
}
