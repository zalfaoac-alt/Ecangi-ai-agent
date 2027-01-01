package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.documents.ShownNumber
import org.json.JSONArray
import org.json.JSONObject

/**
 * A chart the model draws inside an answer or a document: a fenced block named "chart" holding {"type":"bar"|"line"|
 * "pie","title":…,"labels":[…],"values":[…]}, or several rows of numbers as "series":[{"name","values"}], with the
 * "unit" and the "source" of the numbers. Anything that does not parse stays an ordinary code block, so nothing is hidden.
 */
internal data class ChartSpec(
    val line: Boolean,
    val title: String,
    val labels: List<String>,
    val values: List<Double>,
    val pie: Boolean = false,
    /** The name of [values] when other rows of numbers stand beside them. */
    val name: String = "",
    val more: List<Series> = emptyList(),
    val unit: String = "",
    val source: String = ""
) {
    data class Series(val name: String, val values: List<Double>)

    val series: List<Series> get() = listOf(Series(name, values)) + more

    /** Each slice's share of the whole circle. */
    fun shares(): List<Float> = values.map { it / values.size }.let { parts -> if (values.sum().isFinite()) values else parts }
        .let { parts -> parts.sum().let { whole -> parts.map { (it / whole).toFloat() } } }

    /** One line for each label with all its numbers. */
    fun rows(): List<String> = labels.indices.map { labels[it] + ": " + note(it) }

    /** What the numbers are and where they come from; empty when nothing was said. */
    fun footnote(): String = listOf(unit, source).filter { it.isNotBlank() }.joinToString(" · ")

    /** The same picture in words, for a screen reader. */
    fun spoken(): String = (listOf(title) + rows() + footnote()).filter { it.isNotBlank() }.joinToString(". ")

    /** The value of one label, with its percentage in a pie, or the value of each series with its name. */
    fun note(index: Int): String = when {
        more.isNotEmpty() -> series.joinToString(", ") { it.name + " " + shown(it.values[index]) }
        pie -> shown(values[index]) + " (" + ShownNumber.text((shares()[index] * PERCENT).toString().toBigDecimal(), 1) + "%)"
        else -> shown(values[index])
    }

    private fun low() = series.minOf { it.values.minOrNull() ?: 0.0 }.coerceAtMost(0.0)
    private fun high() = series.maxOf { it.values.maxOrNull() ?: 0.0 }.coerceAtLeast(0.0)
    private fun span() = high() - low()

    /** Where each value sits between the lowest (0.0) and highest (1.0) edge; zero is always inside the range. */
    fun fractions(of: List<Double> = values): List<Float> {
        val low = low()
        val span = span()
        // Two very large numbers of opposite signs: their distance is no number, half of each has one.
        return of.map { if (span == 0.0) 0f else if (span.isFinite()) ((it - low) / span).toFloat()
            else ((it / 2 - low / 2) / (high() / 2 - low / 2)).toFloat() }
    }

    /** The zero line's place in the same scale. */
    fun baseline(): Float = fractions(listOf(0.0)).single()

    companion object {
        /** Another kind that was asked for is not drawn as one of these; without a kind it is bars. */
        private val TYPES = setOf("bar", "line", "pie")
        const val MAX_POINTS = 24
        const val MAX_SERIES = 4
        private const val MAX_LABEL = 40
        const val MAX_TITLE = 80
        private const val MAX_SOURCE = 160
        private const val WHOLE_LIMIT = 1e9
        private const val PERCENT = 100
        private const val MAX_SLICES = 8

        fun parse(text: String): ChartSpec? = runCatching { of(JSONObject(text.trim())) }.getOrNull()

        /** Null when the numbers cannot be drawn truthfully: missing, too many, not finite, or a circle of no whole. */
        fun of(json: JSONObject): ChartSpec? {
            val labels = json.getJSONArray("labels")
            val rows = series(json)
            val type = json.optString("type").ifBlank { "bar" }
            val pie = type == "pie"
            val sound = type in TYPES && labels.length() in 1..MAX_POINTS && rows.size in 1..MAX_SERIES &&
                rows.all { row -> row.values.size == labels.length() && row.values.all { it.isFinite() } } &&
                (rows.size == 1 || !pie && rows.none { it.name.isBlank() })
            if (!sound || pie && !oneWhole(rows.first().values)) return null
            return ChartSpec(type == "line", json.optString("title").take(MAX_TITLE),
                (0 until labels.length()).map { labels.optString(it).take(if (pie) MAX_TITLE else MAX_LABEL) },
                rows.first().values, pie, rows.first().name, rows.drop(1),
                json.optString("unit").take(MAX_LABEL), json.optString("source").take(MAX_SOURCE))
        }

        private fun series(json: JSONObject): List<Series> =
            json.optJSONArray("series")?.let { list -> (0 until list.length()).map { at ->
                list.getJSONObject(at).let { Series(it.optString("name").take(MAX_LABEL), numbers(it.getJSONArray("values"))) } }
            } ?: listOf(Series("", numbers(json.getJSONArray("values"))))

        private fun numbers(array: JSONArray) = (0 until array.length()).map { array.getDouble(it) }

        /** A circle shows parts of one whole: a few numbers, none below zero, not all zero. */
        private fun oneWhole(parts: List<Double>) = parts.size <= MAX_SLICES && parts.all { it >= 0 } && parts.sum() > 0

        fun shown(value: Double): String =
            if (value == Math.rint(value) && Math.abs(value) < WHOLE_LIMIT) value.toLong().toString()
            else ShownNumber.text(value.toString().toBigDecimal(), 2)
    }
}
