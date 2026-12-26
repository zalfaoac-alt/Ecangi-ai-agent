package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.TextDocuments.xml

/** The XML of a workbook: typed cells, real formulas with their computed value, readable column widths. */
internal object SheetParts {
    private const val SHEET = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val MAIN = "application/vnd.openxmlformats-officedocument.spreadsheetml"
    private const val NARROW = 10
    private const val WIDE = 60
    private const val LETTERS = 26

    fun of(sheets: List<DocumentTable>): Map<String, String> {
        val styled = sheets.any { sheet -> sheet.rows.any { row -> row.any { it is SheetFormula && it.percent } } }
        val files = sheets.indices.map { "worksheets/sheet${it + 1}.xml" }
        val overrides = listOf("/xl/workbook.xml" to "$MAIN.sheet.main+xml") +
            files.map { "/xl/$it" to "$MAIN.worksheet+xml" } +
            (if (styled) listOf("/xl/styles.xml" to "$MAIN.styles+xml") else emptyList())
        val links = files.map { "worksheet" to it } + (if (styled) listOf("styles" to "styles.xml") else emptyList())
        return buildMap {
            put("[Content_Types].xml", OoxmlDocuments.types(overrides))
            put("_rels/.rels", OoxmlDocuments.relationships(listOf("officeDocument" to "xl/workbook.xml")))
            put("xl/workbook.xml", workbook(sheets))
            put("xl/_rels/workbook.xml.rels", OoxmlDocuments.relationships(links))
            if (styled) put("xl/styles.xml", STYLES)
            sheets.forEachIndexed { index, sheet -> put("xl/${files[index]}", worksheet(sheet)) }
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

    private fun worksheet(table: DocumentTable) = buildString {
        append("<worksheet xmlns=\"$SHEET\">")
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
        append("</sheetData></worksheet>")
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
