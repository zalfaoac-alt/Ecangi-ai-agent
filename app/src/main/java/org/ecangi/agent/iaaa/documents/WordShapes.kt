package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.components.ChartSpec
import org.ecangi.agent.iaaa.documents.OfficeContentVerifier.Shape

/** What an authored Word document must contain, written apart from the writer so one mistake cannot hide in both. */
internal class WordShapes(private val office: OfficeContentVerifier) {
    fun document(request: DocumentRequest): Map<String, Shape> {
        val base = "application/vnd.openxmlformats-officedocument.wordprocessingml"
        val types = arrayListOf("/word/document.xml" to "$base.document.main+xml",
            "/word/styles.xml" to "$base.styles+xml", "/word/numbering.xml" to "$base.numbering+xml")
        val links = arrayListOf("styles" to "styles.xml", "numbering" to "numbering.xml")
        val body = arrayListOf(paragraph(request.title, TITLE, listOf(w("pStyle", a = value("Title")))))
        val across = request.page.width - 144
        for (block in request.blocks) when (block) {
            is DocumentBlock.Heading -> body += paragraph(block.text, 36 - block.level * 2,
                listOf(w("pStyle", a = value("Heading" + block.level))))
            is DocumentBlock.Paragraph -> body += paragraph(block.text)
            is DocumentBlock.Bullets -> body += block.items.map { paragraph(it, null, listOf(
                w("pStyle", a = value("ListBullet")), w("numPr", w("ilvl", a = value("0")), w("numId", a = value("1"))))) }
            is DocumentBlock.Table -> { body += table(block.data, across * 20); body += w("p") }
            is DocumentBlock.Chart -> {
                val number = types.size - 2
                types += "/word/charts/chart$number.xml" to "application/vnd.openxmlformats-officedocument.drawingml.chart+xml"
                links += "chart" to "charts/chart$number.xml"
                body += drawing(number, block.spec, across)
                if (block.spec.source.isNotBlank()) body += paragraph(block.spec.source)
            }
        }
        val size = mapOf("w" to (request.page.width * 20).toString(), "h" to (request.page.height * 20).toString())
        body += w("sectPr", w("pgSz", a = if (request.page.landscape) size + ("orient" to "landscape") else size),
            w("pgMar", a = mapOf("top" to "1440", "right" to "1440", "bottom" to "1440", "left" to "1440",
                "header" to "720", "footer" to "720", "gutter" to "0")))
        return mapOf("[Content_Types].xml" to office.contentTypes(types),
            "_rels/.rels" to office.relationship(listOf("officeDocument" to "word/document.xml")),
            "word/_rels/document.xml.rels" to office.relationship(links), "word/styles.xml" to styles(),
            "word/numbering.xml" to numbering(), "word/document.xml" to w("document", w("body", *body.toTypedArray())))
    }

    private fun value(text: String) = mapOf("val" to text)

    private fun w(name: String, vararg children: Shape, a: Map<String, String> = emptyMap(), text: String? = null) =
        Shape(WORD, name, office.attrs(WORD, a) +
            (if (text != null) mapOf((OfficeContentVerifier.XML to "space") to "preserve") else emptyMap()), children.toList(), text)

    private fun paragraph(words: String, size: Int? = null, first: List<Shape> = emptyList(), turned: Boolean = false): Shape {
        val rtl = office.arabic(words)
        val look = ArrayList<Shape>()
        if (size != null) look += bold(size)
        if (rtl) look += w("rtl")
        val run = ArrayList<Shape>()
        if (look.isNotEmpty()) run += w("rPr", *look.toTypedArray())
        words.replace("\r\n", "\n").replace('\r', '\n').split('\n').forEachIndexed { i, line ->
            if (i != 0) run += w("br")
            run += w("t", text = line)
        }
        val place = if (rtl || turned && !words.any(Char::isLetter)) first + w("bidi") else first
        val body = if (place.isEmpty()) emptyList() else listOf(w("pPr", *place.toTypedArray()))
        return w("p", *body.toTypedArray(), w("r", *run.toTypedArray()))
    }

    private fun bold(size: Int) = listOf(w("b"), w("bCs"), w("sz", a = value("$size")), w("szCs", a = value("$size")))

    private fun table(table: DocumentTable, across: Int): Shape {
        val count = table.allRows.first().size
        val arabic = table.allRows.flatten().any { office.arabic(it.toString()) }
        val rows = table.allRows.mapIndexed { i, row ->
            val header = i == 0 && table.header.isNotEmpty()
            val cells = row.map { w("tc", paragraph(it.toString(), if (header) 22 else null, turned = arabic)) }
            w("tr", *((if (header) listOf(w("trPr", w("tblHeader"))) else emptyList()) + cells).toTypedArray())
        }
        val turned = if (arabic) listOf(w("bidiVisual")) else emptyList()
        val looks = listOf(w("tblStyle", a = value("TableGrid"))) + turned + w("tblW", a = mapOf("w" to "$across", "type" to "dxa"))
        return w("tbl", w("tblPr", *looks.toTypedArray()),
            w("tblGrid", *List(count) { w("gridCol", a = mapOf("w" to (across / count).toString())) }.toTypedArray()),
            *rows.toTypedArray())
    }

    private fun drawing(number: Int, chart: ChartSpec, across: Int): Shape {
        fun wp(name: String, a: Map<String, String> = emptyMap(), vararg inside: Shape) =
            Shape(PLACE, name, office.attrs("", a), inside.toList())
        val link = Shape(CHART, "chart", mapOf((OfficeContentVerifier.OFFICE to "id") to "rId" + (number + 2)))
        val graphic = Shape(DRAWING, "graphic", children = listOf(
            Shape(DRAWING, "graphicData", office.attrs("", mapOf("uri" to CHART)), listOf(link))))
        return w("p", w("r", w("drawing", wp("inline", listOf("distT", "distB", "distL", "distR").associateWith { "0" },
            wp("extent", mapOf("cx" to (across * 12700).toString(), "cy" to "2921000")),
            wp("docPr", mapOf("id" to "$number", "name" to "Chart $number", "descr" to chart.spoken())),
            wp("cNvGraphicFramePr"), graphic))))
    }

    private fun numbering(): Shape = w("numbering",
        w("abstractNum", w("multiLevelType", a = value("hybridMultilevel")),
            w("lvl", w("start", a = value("1")), w("numFmt", a = value("bullet")), w("lvlText", a = value("•")),
                w("lvlJc", a = value("left")), w("pPr", w("ind", a = mapOf("left" to "720", "hanging" to "360"))),
                a = mapOf("ilvl" to "0")), a = mapOf("abstractNumId" to "0")),
        w("num", w("abstractNumId", a = value("0")), a = mapOf("numId" to "1")))

    private fun styles(): Shape {
        fun named(type: String, id: String, name: String, vararg inside: Shape, default: Boolean = false) =
            w("style", w("name", a = value(name)), *inside,
                a = mapOf("type" to type, "styleId" to id) + if (default) mapOf("default" to "1") else emptyMap())
        fun title(id: String, name: String, size: Int, vararg place: Shape) = named("paragraph", id, name,
            w("basedOn", a = value("Normal")), w("next", a = value("Normal")), w("qFormat"),
            w("pPr", *place), w("rPr", *bold(size).toTypedArray()))
        val headings = (1..6).map { level -> title("Heading$level", "heading $level", 36 - level * 2, w("keepNext"),
            w("spacing", a = mapOf("before" to "240", "after" to "80")), w("outlineLvl", a = value("${level - 1}"))) }
        val lines = listOf("top", "left", "bottom", "right", "insideH", "insideV").map {
            w(it, a = mapOf("val" to "single", "sz" to "4", "space" to "0", "color" to "808080")) }
        val sides = listOf("left", "right").map { w(it, a = mapOf("w" to "108", "type" to "dxa")) }
        return w("styles",
            w("docDefaults", w("rPrDefault", w("rPr", w("rFonts", a = mapOf("ascii" to "Calibri", "hAnsi" to "Calibri",
                "eastAsia" to "Calibri", "cs" to "Arial")), w("sz", a = value("22")), w("szCs", a = value("24")))),
                w("pPrDefault", w("pPr", w("spacing", a = mapOf("after" to "120", "line" to "276", "lineRule" to "auto"))))),
            named("paragraph", "Normal", "Normal", w("qFormat"), default = true),
            title("Title", "Title", TITLE, w("spacing", a = mapOf("after" to "240"))), *headings.toTypedArray(),
            named("paragraph", "ListBullet", "List Bullet", w("basedOn", a = value("Normal"))),
            named("table", "TableNormal", "Normal Table", w("tblPr", w("tblCellMar", *sides.toTypedArray())), default = true),
            named("table", "TableGrid", "Table Grid", w("basedOn", a = value("TableNormal")),
                w("pPr", w("spacing", a = mapOf("after" to "0", "line" to "240", "lineRule" to "auto"))),
                w("tblPr", w("tblBorders", *lines.toTypedArray()))))
    }

    private companion object {
        const val WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        const val PLACE = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
        const val DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/main"
        const val CHART = "http://schemas.openxmlformats.org/drawingml/2006/chart"
        const val TITLE = 40
    }
}
