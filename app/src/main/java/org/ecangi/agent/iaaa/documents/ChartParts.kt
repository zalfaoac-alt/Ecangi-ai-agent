package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.components.ChartSpec
import org.ecangi.agent.iaaa.documents.TextDocuments.xml

/** A real Office chart: Word, Excel and PowerPoint draw it themselves, and in Excel it follows its cells. */
internal object ChartParts {
    const val CHART = "http://schemas.openxmlformats.org/drawingml/2006/chart"
    const val TYPE = "application/vnd.openxmlformats-officedocument.drawingml.chart+xml"
    private const val NAMES = "xmlns:c=\"$CHART\" xmlns:a=\"${SlideParts.DRAWING}\" xmlns:r=\"${OoxmlDocuments.OFFICE}\""
    private const val AXES = "<c:axId val=\"1001\"/><c:axId val=\"1002\"/>"

    /** Written out: Word and Excel files made here carry no theme to take colours from. */
    private val COLORS = listOf("0369A1", "EA580C", "16A34A", "7C3AED", "DC2626", "64748B", "0EA5E9", "CA8A04")

    /** Where the numbers stand in a workbook; the default is the order of the chart itself. */
    data class Source(val sheet: String = "Sheet1", val labels: String = "A", val values: List<String> = listOf("B", "C", "D", "E"),
                      val header: Boolean = true) {
        fun cells(column: String, count: Int): String {
            val first = if (header) 2 else 1
            return "'" + sheet.replace("'", "''") + "'!\$$column\$$first:\$$column\$${first + count - 1}"
        }
        fun title(column: String) = "'" + sheet.replace("'", "''") + "'!\$$column\$1"
    }

    fun xml(chart: ChartSpec, source: Source = Source()): String = buildString {
        append("<c:chartSpace $NAMES><c:roundedCorners val=\"0\"/><c:chart>")
        if (chart.title.isBlank()) append("<c:autoTitleDeleted val=\"1\"/>") else append("<c:title><c:tx>" + words(chart.title) +
            "</c:tx><c:overlay val=\"0\"/></c:title><c:autoTitleDeleted val=\"0\"/>")
        append("<c:plotArea><c:layout/>")
        append(plot(chart, chart.series.mapIndexed { at, row -> series(chart, at, row, source) }.joinToString("")))
        if (!chart.pie) append(axes(chart.unit))
        append("</c:plotArea>")
        if (chart.pie || chart.more.isNotEmpty())
            append("<c:legend><c:legendPos val=\"b\"/><c:overlay val=\"0\"/></c:legend>")
        append("<c:plotVisOnly val=\"1\"/><c:dispBlanksAs val=\"gap\"/></c:chart></c:chartSpace>")
    }

    private fun plot(chart: ChartSpec, rows: String): String = when {
        chart.pie -> "<c:pieChart><c:varyColors val=\"1\"/>$rows<c:firstSliceAng val=\"0\"/></c:pieChart>"
        chart.line -> "<c:lineChart><c:grouping val=\"standard\"/><c:varyColors val=\"0\"/>$rows<c:marker val=\"1\"/>$AXES</c:lineChart>"
        else -> "<c:barChart><c:barDir val=\"col\"/><c:grouping val=\"clustered\"/><c:varyColors val=\"0\"/>$rows" +
            "<c:gapWidth val=\"60\"/>$AXES</c:barChart>"
    }

    private fun series(chart: ChartSpec, at: Int, row: ChartSpec.Series, source: Source) = buildString {
        val column = source.values[at]
        append("<c:ser><c:idx val=\"$at\"/><c:order val=\"$at\"/>")
        if (row.name.isNotBlank()) append("<c:tx><c:strRef><c:f>${xml(source.title(column))}</c:f>" +
            cache("str", listOf(row.name)) + "</c:strRef></c:tx>")
        val paint = "<a:solidFill><a:srgbClr val=\"${COLORS[at]}\"/></a:solidFill>"
        if (chart.line) append("<c:spPr><a:ln w=\"28575\">$paint</a:ln></c:spPr>")
        else if (!chart.pie) append("<c:spPr>$paint</c:spPr>")
        if (chart.pie) row.values.indices.forEach { append("<c:dPt><c:idx val=\"$it\"/><c:spPr><a:solidFill>" +
            "<a:srgbClr val=\"${COLORS[it]}\"/></a:solidFill></c:spPr></c:dPt>") }
        if (!chart.line && !chart.pie) append("<c:invertIfNegative val=\"0\"/>")
        append("<c:dLbls><c:showLegendKey val=\"0\"/><c:showVal val=\"${if (chart.pie) 0 else 1}\"/><c:showCatName val=\"0\"/>")
        append("<c:showSerName val=\"0\"/><c:showPercent val=\"${if (chart.pie) 1 else 0}\"/><c:showBubbleSize val=\"0\"/></c:dLbls>")
        append("<c:cat><c:strRef><c:f>${xml(source.cells(source.labels, chart.labels.size))}</c:f>")
        append(cache("str", chart.labels) + "</c:strRef></c:cat>")
        append("<c:val><c:numRef><c:f>${xml(source.cells(column, row.values.size))}</c:f>")
        append(cache("num", row.values.map { it.toBigDecimal().stripTrailingZeros().toPlainString() }) + "</c:numRef></c:val>")
        if (chart.line) append("<c:smooth val=\"0\"/>")
        append("</c:ser>")
    }

    private fun cache(kind: String, values: List<String>) = "<c:${kind}Cache><c:ptCount val=\"${values.size}\"/>" +
        values.mapIndexed { i, value -> "<c:pt idx=\"$i\"><c:v>${xml(value)}</c:v></c:pt>" }.joinToString("") + "</c:${kind}Cache>"

    private fun words(text: String): String {
        val rtl = if (OoxmlDocuments.containsArabic(text)) " rtl=\"1\"" else ""
        return "<c:rich><a:bodyPr/><a:p><a:pPr$rtl><a:defRPr sz=\"1400\" b=\"1\"/></a:pPr>" +
            "<a:r><a:rPr sz=\"1400\" b=\"1\"/><a:t>${xml(text)}</a:t></a:r></a:p></c:rich>"
    }

    /** The scale of the bars always starts at zero in Office when nothing else is said for positive numbers. */
    private fun axes(unit: String): String {
        val title = if (unit.isBlank()) "" else "<c:title><c:tx>" + words(unit) + "</c:tx><c:overlay val=\"0\"/></c:title>"
        return "<c:catAx><c:axId val=\"1001\"/><c:scaling><c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/>" +
            "<c:axPos val=\"b\"/><c:numFmt formatCode=\"General\" sourceLinked=\"0\"/><c:majorTickMark val=\"none\"/>" +
            "<c:minorTickMark val=\"none\"/><c:tickLblPos val=\"low\"/><c:crossAx val=\"1002\"/><c:crosses val=\"autoZero\"/></c:catAx>" +
            "<c:valAx><c:axId val=\"1002\"/><c:scaling><c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/>" +
            "<c:axPos val=\"l\"/><c:majorGridlines/>$title<c:numFmt formatCode=\"General\" sourceLinked=\"0\"/>" +
            "<c:majorTickMark val=\"none\"/><c:minorTickMark val=\"none\"/><c:tickLblPos val=\"nextTo\"/>" +
            "<c:crossAx val=\"1001\"/><c:crosses val=\"autoZero\"/></c:valAx>"
    }

    /** The place of the chart inside a drawing; [link] is its relationship. */
    fun graphic(link: String) = "<a:graphic xmlns:a=\"${SlideParts.DRAWING}\"><a:graphicData uri=\"$CHART\">" +
        "<c:chart xmlns:c=\"$CHART\" xmlns:r=\"${OoxmlDocuments.OFFICE}\" r:id=\"$link\"/></a:graphicData></a:graphic>"
}
