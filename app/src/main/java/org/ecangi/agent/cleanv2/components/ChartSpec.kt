package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject

private const val CENTER = 0.5f
private const val POINT_RADIUS = 6f
private const val BAR_SHARE = 0.6f

/**
 * A chart the model draws inside an answer: a fenced block named "chart" holding {"type":"bar"|"line","title":…,
 * "labels":[…],"values":[…]}. Anything that does not parse stays an ordinary code block, so nothing is hidden.
 */
internal data class ChartSpec(
    val line: Boolean,
    val title: String,
    val labels: List<String>,
    val values: List<Double>
) {
    /** Where each value sits between the lowest (0.0) and highest (1.0) edge; zero is always inside the range. */
    fun fractions(): List<Float> {
        val low = minOf(0.0, values.minOrNull() ?: 0.0)
        val span = maxOf(0.0, values.maxOrNull() ?: 0.0) - low
        return values.map { if (span == 0.0) 0f else ((it - low) / span).toFloat() }
    }

    /** The zero line's place in the same scale. */
    fun baseline(): Float = if (values.isEmpty()) 0f else {
        val low = minOf(0.0, values.min())
        val span = maxOf(0.0, values.max()) - low
        if (span == 0.0) 0f else ((0.0 - low) / span).toFloat()
    }

    companion object {
        const val MAX_POINTS = 24
        private const val MAX_LABEL = 14
        const val MAX_TITLE = 80
        private const val WHOLE_LIMIT = 1e9

        fun parse(text: String): ChartSpec? = runCatching {
            val json = JSONObject(text.trim())
            val labels = json.getJSONArray("labels")
            val values = json.getJSONArray("values")
            val count = labels.length()
            if (count == 0 || count != values.length() || count > MAX_POINTS) return null
            val numbers = (0 until count).map { values.getDouble(it) }
            if (numbers.any { !it.isFinite() }) return null
            ChartSpec(json.optString("type") == "line", json.optString("title").take(MAX_TITLE),
                (0 until count).map { labels.optString(it).take(MAX_LABEL) }, numbers)
        }.getOrNull()

        fun shown(value: Double): String =
            if (value == Math.rint(value) && Math.abs(value) < WHOLE_LIMIT) value.toLong().toString()
            else "%.2f".format(value)
    }
}

/** Draws [spec] as bars or a line, with the labels under it and the values in a row of their own. */
@Composable
internal fun chartView(spec: ChartSpec) {
    val color = MaterialTheme.colorScheme.primary
    val axis = MaterialTheme.colorScheme.outline
    val fractions = spec.fractions()
    val base = spec.baseline()
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        if (spec.title.isNotBlank()) Text(spec.title, style = MaterialTheme.typography.titleSmall)
        Canvas(Modifier.fillMaxWidth().height(160.dp).padding(vertical = 8.dp)) {
            val slot = size.width / spec.values.size
            val zeroY = size.height * (1f - base)
            drawLine(axis, Offset(0f, zeroY), Offset(size.width, zeroY))
            val tops = fractions.mapIndexed { i, f -> Offset(slot * (i + CENTER), size.height * (1f - f)) }
            if (spec.line) {
                tops.zipWithNext().forEach { (a, b) -> drawLine(color, a, b, strokeWidth = 4f) }
                tops.forEach { drawCircle(color, POINT_RADIUS, it) }
            } else tops.forEach { top ->
                val barWidth = slot * BAR_SHARE
                drawRect(color, Offset(top.x - barWidth / 2, minOf(top.y, zeroY)),
                    Size(barWidth, Math.abs(zeroY - top.y)))
            }
        }
        chartRow(spec.labels)
        chartRow(spec.values.map { ChartSpec.shown(it) })
    }
}

@Composable
private fun chartRow(cells: List<String>) {
    Row(Modifier.fillMaxWidth()) {
        cells.forEach {
            Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A fenced block of an answer: a chart when it is a valid "chart" block, otherwise the ordinary code view. */
@Composable
internal fun fencedBlockView(text: String, language: String) {
    val chart = if (language == "chart") ChartSpec.parse(text) else null
    if (chart != null) chartView(chart) else codeBlockView(text, language)
}
