package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.components.ChartSpec
import org.w3c.dom.Element

/** Reads a saved chart back apart from its writer: its kind, title, labels, names and every number. */
internal object ChartVerifier {
    private fun Element.all(name: String): List<Element> =
        getElementsByTagNameNS(ChartParts.CHART, name).let { found -> (0 until found.length).map { found.item(it) as Element } }

    private fun points(place: Element) = place.all("pt").sortedBy { it.getAttribute("idx").toInt() }
        .map { it.all("v").single().textContent }

    fun check(root: Element, chart: ChartSpec) {
        val kind = listOf("pieChart", "lineChart", "barChart").single { root.all(it).isNotEmpty() }
        val asked = if (chart.pie) "pieChart" else if (chart.line) "lineChart" else "barChart"
        val rows = root.all("ser")
        val title = root.all("chart").single().childNodes.let { list -> (0 until list.length).map(list::item) }
            .filterIsInstance<Element>().firstOrNull { it.localName == "title" }?.textContent.orEmpty()
        val sound = kind == asked && title == chart.title && rows.size == chart.series.size &&
            rows.zip(chart.series).all { (row, series) ->
                row.all("tx").flatMap(::points) == listOf(series.name).filter { it.isNotBlank() } &&
                    points(row.all("cat").single()) == chart.labels &&
                    points(row.all("val").single()).map { it.toDouble() } == series.values
            }
        require(sound) { "الرسم البياني لا يطابق الطلب" }
    }
}
