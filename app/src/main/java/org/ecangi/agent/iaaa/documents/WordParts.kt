package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.TextDocuments.xml

/**
 * A Word document he can go on writing in: real headings (Word's own list of contents finds them), real bullets,
 * tables with lines, charts Word draws itself, Arabic from the right, on the paper he asked for.
 */
internal object WordParts {
    private const val WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val PLACE = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
    private const val MAIN = "application/vnd.openxmlformats-officedocument.wordprocessingml."
    /** Twentieths of a point, Word's unit; and the 914400 to an inch of drawings. */
    private const val TWIPS = 20
    private const val EMU = 12700
    private const val MARGIN = 72
    private const val CHART_HEIGHT = 230
    private const val TITLE_SIZE = 40
    private const val HEADING_SIZE = 34

    fun of(request: DocumentRequest): Map<String, String> {
        val charts = request.blocks.filterIsInstance<DocumentBlock.Chart>().map { it.spec }
        val files = charts.indices.map { "charts/chart${it + 1}.xml" }
        return buildMap {
            put("[Content_Types].xml", OoxmlDocuments.types(listOf("/word/document.xml" to MAIN + "document.main+xml",
                "/word/styles.xml" to MAIN + "styles+xml", "/word/numbering.xml" to MAIN + "numbering+xml") +
                files.map { "/word/$it" to ChartParts.TYPE }))
            put("_rels/.rels", OoxmlDocuments.relationships(listOf("officeDocument" to "word/document.xml")))
            put("word/_rels/document.xml.rels", OoxmlDocuments.relationships(
                listOf("styles" to "styles.xml", "numbering" to "numbering.xml") + files.map { "chart" to it }))
            put("word/styles.xml", styles())
            put("word/numbering.xml", NUMBERING)
            put("word/document.xml", document(request))
            charts.forEachIndexed { index, chart -> put("word/${files[index]}", ChartParts.xml(chart)) }
        }
    }

    private fun document(request: DocumentRequest) = buildString {
        val page = request.page
        val room = page.width - 2 * MARGIN
        var chart = 0
        append("<w:document xmlns:w=\"$WORD\" xmlns:r=\"${OoxmlDocuments.OFFICE}\" xmlns:wp=\"$PLACE\"><w:body>")
        append(paragraph(request.title, TITLE_SIZE, "<w:pStyle w:val=\"Title\"/>"))
        request.blocks.forEach { block ->
            when (block) {
                is DocumentBlock.Heading -> append(paragraph(block.text, HEADING_SIZE - (block.level - 1) * 2,
                    "<w:pStyle w:val=\"Heading${block.level}\"/>"))
                is DocumentBlock.Paragraph -> append(paragraph(block.text))
                is DocumentBlock.Bullets -> block.items.forEach { append(paragraph(it, style = BULLET)) }
                is DocumentBlock.Table -> append(table(block.data, room * TWIPS))
                is DocumentBlock.Chart -> {
                    append(drawing(++chart, block.spec.spoken(), room))
                    if (block.spec.source.isNotBlank()) append(paragraph(block.spec.source))
                }
            }
        }
        append("<w:sectPr><w:pgSz w:w=\"${page.width * TWIPS}\" w:h=\"${page.height * TWIPS}\"")
        append((if (page.landscape) " w:orient=\"landscape\"" else "") + "/>")
        append("<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" ")
        append("w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>")
    }

    /** With w:bidi alone Word starts the line at the right; "right" would mean the end of the line, the left side. */
    private fun paragraph(text: String, size: Int? = null, style: String = "", turned: Boolean = false) = buildString {
        val rtl = OoxmlDocuments.containsArabic(text)
        append("<w:p>")
        val bidi = rtl || turned && text.none { it.isLetter() }   // a number in an Arabic table stands under its header
        if (bidi || style.isNotEmpty()) append("<w:pPr>$style${if (bidi) "<w:bidi/>" else ""}</w:pPr>")
        append("<w:r>")
        if (size != null || rtl) {
            append("<w:rPr>")
            if (size != null) append("<w:b/><w:bCs/><w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/>")
            if (rtl) append("<w:rtl/>")
            append("</w:rPr>")
        }
        append(text.split(Regex("\r\n|\r|\n")).joinToString("<w:br/>") {
            "<w:t xml:space=\"preserve\">${OoxmlDocuments.words(it)}</w:t>"
        })
        append("</w:r></w:p>")
    }

    private fun table(table: DocumentTable, room: Int) = buildString {
        val columns = table.allRows.first().size
        val rtl = table.allRows.any { row -> row.any { OoxmlDocuments.containsArabic(it.toString()) } }
        append("<w:tbl><w:tblPr><w:tblStyle w:val=\"TableGrid\"/>${if (rtl) "<w:bidiVisual/>" else ""}")
        append("<w:tblW w:w=\"$room\" w:type=\"dxa\"/></w:tblPr><w:tblGrid>")
        repeat(columns) { append("<w:gridCol w:w=\"${room / columns}\"/>") }
        append("</w:tblGrid>")
        table.allRows.forEachIndexed { index, row ->
            val head = index == 0 && table.header.isNotEmpty()
            append("<w:tr>")
            if (head) append("<w:trPr><w:tblHeader/></w:trPr>")
            row.forEach { append("<w:tc>${paragraph(it.toString(), if (head) HEADER_SIZE else null, turned = rtl)}</w:tc>") }
            append("</w:tr>")
        }
        // An empty line after it: two tables that touch would become one in Word.
        append("</w:tbl><w:p/>")
    }

    private fun drawing(number: Int, spoken: String, room: Int) = "<w:p><w:r><w:drawing>" +
        "<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"${room * EMU}\" cy=\"${CHART_HEIGHT * EMU}\"/>" +
        "<wp:docPr id=\"$number\" name=\"Chart $number\" descr=\"${xml(spoken)}\"/><wp:cNvGraphicFramePr/>" +
        ChartParts.graphic("rId${number + 2}") + "</wp:inline></w:drawing></w:r></w:p>"

    private const val HEADER_SIZE = 22
    private const val BULLET = "<w:pStyle w:val=\"ListBullet\"/><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr>"

    private const val NUMBERING = "<w:numbering xmlns:w=\"$WORD\"><w:abstractNum w:abstractNumId=\"0\">" +
        "<w:multiLevelType w:val=\"hybridMultilevel\"/><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"bullet\"/>" +
        "<w:lvlText w:val=\"•\"/><w:lvlJc w:val=\"left\"/><w:pPr><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr></w:lvl>" +
        "</w:abstractNum><w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num></w:numbering>"

    private fun styles() = buildString {
        append("<w:styles xmlns:w=\"$WORD\"><w:docDefaults><w:rPrDefault><w:rPr>")
        append("<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:eastAsia=\"Calibri\" w:cs=\"Arial\"/>")
        append("<w:sz w:val=\"22\"/><w:szCs w:val=\"24\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>")
        append("<w:spacing w:after=\"120\" w:line=\"276\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>")
        append("<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/></w:style>")
        append(style("Title", "Title", "<w:pPr><w:spacing w:after=\"240\"/></w:pPr>", TITLE_SIZE))
        (1..6).forEach { level -> append(style("Heading$level", "heading $level", "<w:pPr><w:keepNext/>" +
            "<w:spacing w:before=\"240\" w:after=\"80\"/><w:outlineLvl w:val=\"${level - 1}\"/></w:pPr>", HEADING_SIZE - (level - 1) * 2)) }
        append("<w:style w:type=\"paragraph\" w:styleId=\"ListBullet\"><w:name w:val=\"List Bullet\"/><w:basedOn w:val=\"Normal\"/></w:style>")
        append("<w:style w:type=\"table\" w:default=\"1\" w:styleId=\"TableNormal\"><w:name w:val=\"Normal Table\"/><w:tblPr>")
        append("<w:tblCellMar><w:left w:w=\"108\" w:type=\"dxa\"/><w:right w:w=\"108\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr></w:style>")
        append("<w:style w:type=\"table\" w:styleId=\"TableGrid\"><w:name w:val=\"Table Grid\"/><w:basedOn w:val=\"TableNormal\"/>")
        append("<w:pPr><w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr><w:tblPr><w:tblBorders>")
        listOf("top", "left", "bottom", "right", "insideH", "insideV")
            .forEach { append("<w:$it w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"808080\"/>") }
        append("</w:tblBorders></w:tblPr></w:style></w:styles>")
    }

    private fun style(id: String, name: String, paragraph: String, size: Int) =
        "<w:style w:type=\"paragraph\" w:styleId=\"$id\"><w:name w:val=\"$name\"/><w:basedOn w:val=\"Normal\"/>" +
            "<w:next w:val=\"Normal\"/><w:qFormat/>$paragraph<w:rPr><w:b/><w:bCs/><w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/></w:rPr></w:style>"
}
