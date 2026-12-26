package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.OfficeContentVerifier.Shape

/** What an authored workbook must contain, written apart from the writer so one mistake cannot hide in both. */
internal class SheetShapes(private val office: OfficeContentVerifier) {
    fun workbook(sheets: List<DocumentTable>): Map<String, Shape> {
        val percent = sheets.flatMap { it.rows }.flatten().any { (it as? SheetFormula)?.percent == true }
        val base = "application/vnd.openxmlformats-officedocument.spreadsheetml"
        val types = ArrayList<Pair<String, String>>()
        val links = ArrayList<Pair<String, String>>()
        val parts = LinkedHashMap<String, Shape>()
        types += "/xl/workbook.xml" to "$base.sheet.main+xml"
        for ((i, sheet) in sheets.withIndex()) {
            val file = "worksheets/sheet" + (i + 1) + ".xml"
            types += "/xl/$file" to "$base.worksheet+xml"
            links += "worksheet" to file
            parts["xl/$file"] = sheet(sheet)
        }
        if (percent) {
            types += "/xl/styles.xml" to "$base.styles+xml"
            links += "styles" to "styles.xml"
            parts["xl/styles.xml"] = styles()
        }
        parts["[Content_Types].xml"] = office.contentTypes(types)
        parts["_rels/.rels"] = office.relationship(listOf("officeDocument" to "xl/workbook.xml"))
        parts["xl/_rels/workbook.xml.rels"] = office.relationship(links)
        val listed = sheets.mapIndexed { i, sheet ->
            val id = (i + 1).toString()
            Shape(OfficeContentVerifier.SHEET, "sheet", office.attrs("", mapOf("name" to sheet.name, "sheetId" to id)) +
                ((OfficeContentVerifier.OFFICE to "id") to "rId$id"))
        }
        parts["xl/workbook.xml"] = office.x("workbook", office.x("bookViews", office.x("workbookView")),
            office.group("sheets", listed))
        return parts
    }

    private fun sheet(table: DocumentTable): Shape {
        val body = ArrayList<Shape>()
        if (table.allRows.flatten().any { it is String && office.arabic(it) })
            body += office.x("sheetViews",
                office.x("sheetView", a = mapOf("workbookViewId" to "0", "rightToLeft" to "1")))
        val columns = table.allRows.first().indices.map { c ->
            val longest = table.allRows.map { row -> words(row[c]).length }.max()
            val at = (c + 1).toString()
            office.x("col", a = mapOf("min" to at, "max" to at, "customWidth" to "1",
                "width" to minOf(MAX_WIDTH, maxOf(MIN_WIDTH, longest + 2)).toString()))
        }
        body += office.group("cols", columns)
        val rows = table.allRows.mapIndexed { r, row ->
            val number = (r + 1).toString()
            office.group("row", row.mapIndexed { c, value -> cell(column(c) + number, value) }, mapOf("r" to number))
        }
        body += office.group("sheetData", rows)
        return office.group("worksheet", body)
    }

    private fun words(value: Any) = if (value is SheetFormula) value.shown else value.toString()

    private fun cell(address: String, value: Any): Shape = when (value) {
        is Boolean -> office.x("c", office.x("v", text = if (value) "1" else "0"),
            a = mapOf("r" to address, "t" to "b"))
        is Number -> office.x("c", office.x("v", text = value.toString(), numeric = true), a = mapOf("r" to address))
        is SheetFormula -> office.x("c", office.x("f", text = value.text),
            office.x("v", text = value.value.toPlainString(), numeric = true),
            a = if (value.percent) mapOf("r" to address, "s" to "1") else mapOf("r" to address))
        else -> office.x("c", office.x("is", office.x("t", text = value.toString(), preserve = true)),
            a = mapOf("r" to address, "t" to "inlineStr"))
    }

    private fun column(index: Int): String {
        var n = index
        val reversed = StringBuilder()
        do { reversed.append('A' + n % ALPHABET); n = n / ALPHABET - 1 } while (n >= 0)
        return reversed.reverse().toString()
    }

    private fun counted(name: String, vararg items: Shape) =
        office.group(name, items.toList(), mapOf("count" to items.size.toString()))

    private fun format(vararg extra: Pair<String, String>) = office.x("xf",
        a = mapOf("numFmtId" to "0", "fontId" to "0", "fillId" to "0", "borderId" to "0") + extra)

    private fun styles() = office.x("styleSheet",
        counted("numFmts", office.x("numFmt", a = mapOf("numFmtId" to PERCENT, "formatCode" to "0.0%"))),
        counted("fonts", office.x("font", office.x("sz", a = mapOf("val" to "11")),
            office.x("name", a = mapOf("val" to "Calibri")))),
        counted("fills", office.x("fill", office.x("patternFill", a = mapOf("patternType" to "none"))),
            office.x("fill", office.x("patternFill", a = mapOf("patternType" to "gray125")))),
        counted("borders", office.group("border", listOf("left", "right", "top", "bottom", "diagonal")
            .map { office.x(it) })),
        counted("cellStyleXfs", format()),
        counted("cellXfs", format("xfId" to "0"),
            format("numFmtId" to PERCENT, "xfId" to "0", "applyNumberFormat" to "1")),
        counted("cellStyles", office.x("cellStyle", a = mapOf("name" to "Normal", "xfId" to "0", "builtinId" to "0"))))

    private companion object {
        const val PERCENT = "164"
        const val MIN_WIDTH = 10
        const val MAX_WIDTH = 60
        const val ALPHABET = 26
    }
}
