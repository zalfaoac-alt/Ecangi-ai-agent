package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.components.ChartSpec
import org.ecangi.agent.iaaa.documents.TextDocuments.xml

/** The smallest package that PowerPoint, Google Slides and LibreOffice all open: one layout, plain shapes. */
internal object SlideParts {
    const val DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/main"
    const val SHOW = "http://schemas.openxmlformats.org/presentationml/2006/main"
    private const val NAMES = "xmlns:a='$DRAWING' xmlns:r='${OoxmlDocuments.OFFICE}' xmlns:p='$SHOW'"
    private const val APP = "application/vnd.openxmlformats-officedocument.presentationml."
    private const val WIDTH = 12192000
    private const val HEIGHT = 6858000
    private const val MARGIN = 685800
    private const val INNER = WIDTH - 2 * MARGIN
    private const val TITLE_TOP = 457200
    private const val TITLE_HEIGHT = 1066800
    private const val BODY_TOP = 1676400
    private const val BODY_HEIGHT = 4495800
    private const val ROW_HEIGHT = 400000
    private const val OPENING_TOP = 2514600
    private const val OPENING_SIZE = 4400
    private const val TITLE_SIZE = 3200
    private const val BODY_SIZE = 2400
    private const val TABLE_SIZE = 1600
    private const val SOURCE_SIZE = 1200
    private const val SOURCE_HEIGHT = 400000
    private const val TITLE_COLOR = "accent1"
    private const val BODY_COLOR = "tx1"
    private const val PLAIN_COLOR = "bg1"

    fun of(slides: List<Slide>): Map<String, String> {
        val numbers = slides.indices.map { it + 1 }
        val charts = numbers.filter { slides[it - 1].chart != null }
        val parts = linkedMapOf(
            "[Content_Types].xml" to OoxmlDocuments.types(listOf(
                "/ppt/presentation.xml" to APP + "presentation.main+xml",
                "/ppt/slideMasters/slideMaster1.xml" to APP + "slideMaster+xml",
                "/ppt/slideLayouts/slideLayout1.xml" to APP + "slideLayout+xml",
                "/ppt/theme/theme1.xml" to "application/vnd.openxmlformats-officedocument.theme+xml") +
                numbers.map { "/ppt/slides/slide$it.xml" to APP + "slide+xml" } +
                charts.map { "/ppt/charts/chart$it.xml" to ChartParts.TYPE }),
            "_rels/.rels" to OoxmlDocuments.relationships(listOf("officeDocument" to "ppt/presentation.xml")),
            "ppt/presentation.xml" to presentation(numbers),
            "ppt/_rels/presentation.xml.rels" to OoxmlDocuments.relationships(
                listOf("slideMaster" to "slideMasters/slideMaster1.xml") +
                    numbers.map { "slide" to "slides/slide$it.xml" }),
            "ppt/slideMasters/slideMaster1.xml" to master(),
            "ppt/slideMasters/_rels/slideMaster1.xml.rels" to OoxmlDocuments.relationships(
                listOf("slideLayout" to "../slideLayouts/slideLayout1.xml", "theme" to "../theme/theme1.xml")),
            "ppt/slideLayouts/slideLayout1.xml" to
                "<p:sldLayout $NAMES type='blank' preserve='1'><p:cSld name='Blank'>" +
                tree("") + "</p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>",
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to OoxmlDocuments.relationships(
                listOf("slideMaster" to "../slideMasters/slideMaster1.xml")),
            "ppt/theme/theme1.xml" to SlideTheme.xml()
        )
        slides.forEachIndexed { index, slide ->
            parts["ppt/slides/slide${index + 1}.xml"] = slide(slide, opening = index == 0)
            parts["ppt/slides/_rels/slide${index + 1}.xml.rels"] = OoxmlDocuments.relationships(
                listOf("slideLayout" to "../slideLayouts/slideLayout1.xml") +
                    if (slide.chart == null) emptyList() else listOf("chart" to "../charts/chart${index + 1}.xml"))
            slide.chart?.let { parts["ppt/charts/chart${index + 1}.xml"] = ChartParts.xml(it) }
        }
        return parts
    }

    private fun presentation(numbers: List<Int>) = buildString {
        append("<p:presentation $NAMES><p:sldMasterIdLst><p:sldMasterId id='2147483648' r:id='rId1'/>")
        append("</p:sldMasterIdLst><p:sldIdLst>")
        numbers.forEach { append("<p:sldId id='${255 + it}' r:id='rId${it + 1}'/>") }
        append("</p:sldIdLst><p:sldSz cx='$WIDTH' cy='$HEIGHT'/><p:notesSz cx='$HEIGHT' cy='9144000'/>")
        append("</p:presentation>")
    }

    private fun tree(shapes: String) =
        "<p:spTree><p:nvGrpSpPr><p:cNvPr id='1' name=''/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>" +
        "<p:grpSpPr><a:xfrm><a:off x='0' y='0'/><a:ext cx='0' cy='0'/><a:chOff x='0' y='0'/>" +
        "<a:chExt cx='0' cy='0'/></a:xfrm></p:grpSpPr>$shapes</p:spTree>"

    private fun back(color: String) = "<p:bg><p:bgPr>" + paint(color) + "<a:effectLst/></p:bgPr></p:bg>"

    private fun master() = "<p:sldMaster $NAMES><p:cSld>" + back(PLAIN_COLOR) + tree("") +
        "</p:cSld><p:clrMap bg1='lt1' tx1='dk1' bg2='lt2' tx2='dk2' " +
        "accent1='accent1' accent2='accent2' accent3='accent3' accent4='accent4' accent5='accent5' " +
        "accent6='accent6' hlink='hlink' folHlink='folHlink'/><p:sldLayoutIdLst>" +
        "<p:sldLayoutId id='2147483649' r:id='rId1'/></p:sldLayoutIdLst>" +
        "<p:txStyles><p:titleStyle/><p:bodyStyle/><p:otherStyle/></p:txStyles></p:sldMaster>"

    private fun slide(slide: Slide, opening: Boolean): String {
        val color = if (opening) PLAIN_COLOR else TITLE_COLOR
        val title = shape("Title", if (opening) OPENING_TOP else TITLE_TOP, TITLE_HEIGHT, color,
            paragraph(Slide.Line(slide.title, false), if (opening) OPENING_SIZE else TITLE_SIZE, color))
        val body = when {
            slide.table != null -> table(slide.table)
            slide.chart != null -> chart(slide.chart)
            slide.lines.isEmpty() -> ""
            else -> shape("Content", BODY_TOP, BODY_HEIGHT, BODY_COLOR,
                slide.lines.joinToString("") { paragraph(it, BODY_SIZE, BODY_COLOR) })
        }
        val behind = if (!opening) "" else back(TITLE_COLOR)
        return "<p:sld $NAMES><p:cSld>$behind" + tree(title + body) +
            "</p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"
    }

    private fun shape(name: String, top: Int, height: Int, color: String, paragraphs: String) = buildString {
        append("<p:sp><p:nvSpPr><p:cNvPr id='${if (name == "Title") 2 else 3}' name='$name'/><p:cNvSpPr txBox='1'/>")
        append("<p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x='$MARGIN' y='$top'/><a:ext cx='$INNER' cy='$height'/>")
        append("</a:xfrm><a:prstGeom prst='rect'><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody>")
        append("<a:bodyPr wrap='square' anchor='${if (color == BODY_COLOR) "t" else "ctr"}'><a:normAutofit/>")
        append("</a:bodyPr><a:lstStyle/>$paragraphs</p:txBody></p:sp>")
    }

    private fun paint(color: String) = "<a:solidFill><a:schemeClr val='$color'/></a:solidFill>"

    private fun paragraph(line: Slide.Line, size: Int, color: String, right: Boolean = false) = buildString {
        val rtl = OoxmlDocuments.containsArabic(line.text)
        val side = if (rtl) " algn='r' rtl='1'" else if (right) " algn='r' rtl='0'" else " algn='l' rtl='0'"
        val hang = if (!line.bullet) "" else (if (rtl) " marR='342900'" else " marL='342900'") + " indent='-342900'"
        append("<a:p><a:pPr$hang$side><a:spcBef><a:spcPts val='600'/></a:spcBef>")
        if (line.bullet) append("<a:buFont typeface='Arial'/><a:buChar char='•'/>") else append("<a:buNone/>")
        append("</a:pPr><a:r><a:rPr lang='${if (rtl) "ar" else "en"}' sz='$size'")
        append((if (color == BODY_COLOR) "" else " b='1'") + " dirty='0'>")
        append(paint(color) + "</a:rPr>")
        append("<a:t>${OoxmlDocuments.words(line.text)}</a:t></a:r></a:p>")
    }

    private fun chart(chart: ChartSpec): String = "<p:graphicFrame><p:nvGraphicFramePr>" +
        "<p:cNvPr id='3' name='Chart' descr='${xml(chart.spoken())}'/><p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr>" +
        "<p:xfrm><a:off x='$MARGIN' y='$BODY_TOP'/><a:ext cx='$INNER' cy='$BODY_HEIGHT'/></p:xfrm>" +
        ChartParts.graphic("rId2") + "</p:graphicFrame>" +
        if (chart.source.isBlank()) "" else shape("Source", BODY_TOP + BODY_HEIGHT, SOURCE_HEIGHT, BODY_COLOR,
            paragraph(Slide.Line(chart.source, false), SOURCE_SIZE, BODY_COLOR)).replace("id='3'", "id='4'")

    private fun table(table: DocumentTable) = buildString {
        val rows = table.allRows
        val rtl = rows.flatten().any { OoxmlDocuments.containsArabic(it.toString()) }
        val width = INNER / rows.first().size
        append("<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id='3' name='Table'/><p:cNvGraphicFramePr/><p:nvPr/>")
        append("</p:nvGraphicFramePr><p:xfrm><a:off x='$MARGIN' y='$BODY_TOP'/>")
        append("<a:ext cx='$INNER' cy='${ROW_HEIGHT * rows.size}'/></p:xfrm><a:graphic>")
        append("<a:graphicData uri='http://schemas.openxmlformats.org/drawingml/2006/table'><a:tbl>")
        append("<a:tblPr firstRow='1'${if (rtl) " rtl='1'" else ""}/><a:tblGrid>")
        repeat(rows.first().size) { append("<a:gridCol w='$width'/>") }
        append("</a:tblGrid>")
        rows.forEachIndexed { index, row ->
            append("<a:tr h='$ROW_HEIGHT'>")
            row.forEach { cell ->
                val head = index == 0 && table.header.isNotEmpty()
                append("<a:tc><a:txBody><a:bodyPr/><a:lstStyle/>" + paragraph(
                    Slide.Line(cell.toString(), false), TABLE_SIZE, if (head) PLAIN_COLOR else BODY_COLOR, rtl))
                append("</a:txBody><a:tcPr>" + listOf("lnL", "lnR", "lnT", "lnB").joinToString("") {
                    "<a:$it w='9525'>" + paint(TITLE_COLOR) + "</a:$it>"
                } + (if (head) paint(TITLE_COLOR) else "") + "</a:tcPr></a:tc>")
            }
            append("</a:tr>")
        }
        append("</a:tbl></a:graphicData></a:graphic></p:graphicFrame>")
    }
}
