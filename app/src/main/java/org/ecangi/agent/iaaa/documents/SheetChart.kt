package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.components.ChartSpec
import org.json.JSONArray
import org.json.JSONObject

/** ART-06: a chart beside the cells of its own sheet; when he changes a cell in Excel, the chart follows. */
internal data class SheetChart(val spec: ChartSpec, val source: ChartParts.Source) {
    companion object {
        /** From {"type","title","labels":"A","values":["B"]}, where the letters are columns of [table]. */
        fun of(given: JSONObject, table: DocumentTable): SheetChart {
            val columns = given.getJSONArray("values").let { list -> (0 until list.length()).map { list.getString(it) } }
            val labels = given.optString("labels", "A")
            val rows = JSONArray(columns.map { column ->
                JSONObject().put("name", name(table, column)).put("values", JSONArray(table.rows.map { number(cell(it, column)) }))
            })
            val chart = JSONObject(given.toString()).put("series", rows)
                .put("labels", JSONArray(table.rows.map { shown(cell(it, labels)) }))
            val spec = requireNotNull(ChartSpec.of(chart)) { "أرقام الرسم البياني لا تصلح لهذا النوع من الرسوم" }
            return SheetChart(spec, ChartParts.Source(table.name, labels, columns, table.header.isNotEmpty()))
        }

        private fun at(column: String) = CellAddress.of(column + "1").column - 1

        private fun name(table: DocumentTable, column: String) =
            if (table.header.isEmpty()) column else shown(cell(table.header, column)).ifBlank { column }

        private fun cell(row: List<Any>, column: String): Any =
            requireNotNull(row.getOrNull(at(column))) { "العمود $column خارج الجدول" }

        private fun shown(value: Any) = if (value is SheetFormula) value.shown else value.toString()

        private fun number(value: Any): Double = when (value) {
            is SheetFormula -> value.value.toDouble()
            is Number -> value.toDouble()
            else -> throw IllegalArgumentException("الرسم البياني يحتاج أرقامًا: ${value.toString().take(DocumentChange.SAID)}")
        }
    }
}
