package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.TextDocuments.xml

/** The XML of a workbook: typed cells, real formulas with their computed value, readable column widths. */
internal object SheetParts {
    private const val SHEET = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val MAIN = "application/vnd.openxmlformats-officedocument.spreadsheetml"
    private const val NARROW = 10
    private const val WIDE = 60
    private const val LETTERS = 26
    private const val CHART_COLUMNS = 8
    private const val CHART_ROWS = 18
    private const val PLACE = "http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing"
    private const val DRAWING_TYPE = "application/vnd.openxmlformats-officedocument.drawing+xml"

    fun of(sheets: List<DocumentTable>, page: PageSetup = PageSetup()): Map<String, String> {
        val drawn = sheets.withIndex().filter { it.value.chart != null }.map { it.index }
        val styled = sheets.any { sheet -> sheet.rows.any { row -> row.any { it is SheetFormula && it.percent } } }
        val files = sheets.indices.map { "worksheets/sheet${it + 1}.xml" }
        val overrides = listOf("/xl/workbook.xml" to "$MAIN.sheet.main+xml") +
            files.map { "/xl/$it" to "$MAIN.worksheet+xml" } +
            (if (styled) listOf("/xl/styles.xml" to "$MAIN.styles+xml") else emptyList()) + drawn.flatMap {
                listOf("/xl/drawings/drawing${it + 1}.xml" to DRAWING_TYPE, "/xl/charts/chart${it + 1}.xml" to ChartParts.TYPE) }
        val links = files.map { "worksheet" to it } + (if (styled) listOf("styles" to "styles.xml") else emptyList())
        return buildMap {
            put("[Content_Types].xml", OoxmlDocuments.types(overrides))
            put("_rels/.rels", OoxmlDocuments.relationships(listOf("officeDocument" to "xl/workbook.xml")))
            put("xl/workbook.xml", workbook(sheets))
            put("xl/_rels/workbook.xml.rels", OoxmlDocuments.relationships(links))
            if (styled) put("xl/styles.xml", STYLES)
            sheets.forEachIndexed { index, sheet -> put("xl/${files[index]}", worksheet(sheet, page)) }
            drawn.forEach { index ->
                val chart = sheets[index].chart!!
                put("xl/worksheets/_rels/sheet${index + 1}.xml.rels",
                    OoxmlDocuments.relationships(listOf("drawing" to "../drawings/drawing${index + 1}.xml")))
                put("xl/drawings/drawing${index + 1}.xml", drawing(sheets[index], chart.spec.spoken()))
                put("xl/drawings/_rels/drawing${index + 1}.xml.rels",
                    OoxmlDocuments.relationships(listOf("chart" to "../charts/chart${index + 1}.xml")))
                put("xl/charts/chart${index + 1}.xml", ChartParts.xml(chart.spec, chart.source))
            }
        }
    }

    private fun workbook(sheets: List<DocumentTable>) = buildString {
        append("<workbook xmlns=\"$SHEET\" xmlns:r=\"${OoxmlDocuments.OFFICE}\">")
        append("<bookViews><workbookView/></bookViews><sheets>")
        sheets.forEachIndexed { index, sheet ->
            append("<sheet name=\"${xml(sheet.name)}\" sheetId=\"${index + 1}\" r:id=\"rId${index + 1}\"/>")
        }
        append("</sheets></workbook>")
    }

    /** The chart stands beside the last column, so it hides no cell. */
    private fun drawing(table: DocumentTable, spoken: String): String {
        val from = table.allRows.first().size + 1
        fun place(name: String, column: Int, row: Int) = "<xdr:$name><xdr:col>$column</xdr:col><xdr:colOff>0</xdr:colOff>" +
            "<xdr:row>$row</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:$name>"
        return "<xdr:wsDr xmlns:xdr=\"$PLACE\" xmlns:a=\"${SlideParts.DRAWING}\"><xdr:twoCellAnchor>" +
            place("from", from, 0) + place("to", from + CHART_COLUMNS, CHART_ROWS) +
            "<xdr:graphicFrame macro=\"\"><xdr:nvGraphicFramePr><xdr:cNvPr id=\"2\" name=\"Chart\" descr=\"${xml(spoken)}\"/>" +
            "<xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr><xdr:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/></xdr:xfrm>" +
            ChartParts.graphic("rId1") + "</xdr:graphicFrame><xdr:clientData/></xdr:twoCellAnchor></xdr:wsDr>"
    }

    private fun worksheet(table: DocumentTable, page: PageSetup) = buildString {
        append("<worksheet xmlns=\"$SHEET\" xmlns:r=\"${OoxmlDocuments.OFFICE}\">")
        append("<sheetPr><pageSetUpPr fitToPage=\"1\"/></sheetPr>")
        if (table.allRows.any { row -> row.any { it is String && OoxmlDocuments.containsArabic(it) } }) {
            append("<sheetViews><sheetView workbookViewId=\"0\" rightToLeft=\"1\"/></sheetViews>")
        }
        append("<cols>")
        table.allRows.first().indices.forEach { column ->
            val longest = table.allRows.maxOf { shown(it[column]).length }
            append("<col min=\"${column + 1}\" max=\"${column + 1}\" ")
            append("width=\"${(longest + 2).coerceIn(NARROW, WIDE)}\" customWidth=\"1\"/>")
        }
        append("</cols><sheetData>")
        table.allRows.forEachIndexed { index, row ->
            append("<row r=\"${index + 1}\">")
            row.forEachIndexed { column, value -> append(cell(columnName(column) + (index + 1), value)) }
            append("</row>")
        }
        append("</sheetData>")
        // Printed as wide as one page, on as many pages as the rows need.
        append("<pageSetup paperSize=\"${page.paper.excel}\" orientation=\"${if (page.landscape) "landscape" else "portrait"}\" ")
        append("fitToWidth=\"1\" fitToHeight=\"0\"/>")
        if (table.chart != null) append("<drawing r:id=\"rId1\"/>")
        append("</worksheet>")
    }

    private fun shown(value: Any) = if (value is SheetFormula) value.shown else value.toString()

    private fun cell(ref: String, value: Any): String = when (value) {
        is Boolean -> "<c r=\"$ref\" t=\"b\"><v>${if (value) 1 else 0}</v></c>"
        is Number -> "<c r=\"$ref\"><v>$value</v></c>"
        is SheetFormula -> "<c r=\"$ref\"${if (value.percent) " s=\"1\"" else ""}><f>${xml(value.text)}</f>" +
            "<v>${value.value.toPlainString()}</v></c>"
        else -> "<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${xml(value.toString())}</t></is></c>"
    }

    private fun columnName(index: Int): String {
        var value = index + 1
        val name = StringBuilder()
        while (value > 0) {
            value--
            name.append('A' + value % LETTERS)
            value /= LETTERS
        }
        return name.reverse().toString()
    }

    /** One extra cell style: a percentage with one decimal. */
    private const val PLAIN = "numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\""
    private const val STYLES = "<styleSheet xmlns=\"$SHEET\">" +
        "<numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"0.0%\"/></numFmts>" +
        "<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
        "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill>" +
        "<fill><patternFill patternType=\"gray125\"/></fill></fills>" +
        "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
        "<cellStyleXfs count=\"1\"><xf $PLAIN/></cellStyleXfs>" +
        "<cellXfs count=\"2\"><xf $PLAIN xfId=\"0\"/>" +
        "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/></cellXfs>" +
        "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>"
}
