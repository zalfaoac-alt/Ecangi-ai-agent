package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.OfficeContentVerifier.Shape

/** What an authored workbook must contain, written apart from the writer so one mistake cannot hide in both. */
internal class SheetShapes(private val office: OfficeContentVerifier) {
    fun workbook(sheets: List<DocumentTable>, page: PageSetup): Map<String, Shape> {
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
            parts["xl/$file"] = sheet(sheet, page)
        }
        if (percent) {
            types += "/xl/styles.xml" to "$base.styles+xml"
            links += "styles" to "styles.xml"
            parts["xl/styles.xml"] = styles()
        }
        for ((i, sheet) in sheets.withIndex()) if (sheet.chart != null) drawing(i + 1, sheet, types, parts)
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

    private fun drawing(
        number: Int, table: DocumentTable, types: MutableList<Pair<String, String>>, parts: MutableMap<String, Shape>
    ) {
        types += "/xl/drawings/drawing$number.xml" to "application/vnd.openxmlformats-officedocument.drawing+xml"
        types += "/xl/charts/chart$number.xml" to "application/vnd.openxmlformats-officedocument.drawingml.chart+xml"
        parts["xl/worksheets/_rels/sheet$number.xml.rels"] = office.relationship(listOf("drawing" to "../drawings/drawing$number.xml"))
        parts["xl/drawings/_rels/drawing$number.xml.rels"] = office.relationship(listOf("chart" to "../charts/chart$number.xml"))
        fun d(name: String, vararg inside: Shape, a: Map<String, String> = emptyMap(), text: String? = null) =
            Shape(PLACE, name, office.attrs("", a), inside.toList(), text)
        fun a(name: String, vararg inside: Shape, a: Map<String, String> = emptyMap()) =
            Shape(DRAWING, name, office.attrs("", a), inside.toList())
        fun corner(name: String, column: Int, row: Int) = d(name, d("col", text = "$column"), d("colOff", text = "0"),
            d("row", text = "$row"), d("rowOff", text = "0"))
        val first = table.allRows.first().size + 1
        val link = Shape(CHART, "chart", mapOf((OfficeContentVerifier.OFFICE to "id") to "rId1"))
        val frame = d("graphicFrame", d("nvGraphicFramePr", d("cNvPr",
            a = mapOf("id" to "2", "name" to "Chart", "descr" to table.chart!!.spec.spoken())), d("cNvGraphicFramePr")),
            d("xfrm", a("off", a = mapOf("x" to "0", "y" to "0")), a("ext", a = mapOf("cx" to "0", "cy" to "0"))),
            a("graphic", a("graphicData", link, a = mapOf("uri" to CHART))), a = mapOf("macro" to ""))
        parts["xl/drawings/drawing$number.xml"] =
            d("wsDr", d("twoCellAnchor", corner("from", first, 0), corner("to", first + 8, 18), frame, d("clientData")))
    }

    private fun sheet(table: DocumentTable, page: PageSetup): Shape {
        val body = arrayListOf(office.x("sheetPr", office.x("pageSetUpPr", a = mapOf("fitToPage" to "1"))))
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
        body += office.x("pageSetup", a = mapOf("paperSize" to page.paper.excel.toString(), "fitToWidth" to "1",
            "fitToHeight" to "0", "orientation" to if (page.landscape) "landscape" else "portrait"))
        if (table.chart != null) body += Shape(OfficeContentVerifier.SHEET, "drawing",
            mapOf((OfficeContentVerifier.OFFICE to "id") to "rId1"))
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
        const val PLACE = "http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing"
        const val DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/main"
        const val CHART = "http://schemas.openxmlformats.org/drawingml/2006/chart"
    }
}
