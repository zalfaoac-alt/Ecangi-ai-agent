package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject

private const val CENTER = 0.5f
private const val POINT_RADIUS = 6f
private const val BAR_SHARE = 0.6f

/**
 * A chart the model draws inside an answer: a fenced block named "chart" holding {"type":"bar"|"line"|"pie","title":…,
 * "labels":[…],"values":[…]}. Anything that does not parse stays an ordinary code block, so nothing is hidden.
 */
internal data class ChartSpec(
    val line: Boolean,
    val title: String,
    val labels: List<String>,
    val values: List<Double>,
    val pie: Boolean = false
) {
    /** Each slice's share of the whole circle. */
    fun shares(): List<Float> = values.sum().let { whole -> values.map { (it / whole).toFloat() } }

    /** The same picture in words, for a screen reader. */
    fun spoken(): String = (listOf(title) + labels.indices.map { labels[it] + ": " + note(it) })
        .filter { it.isNotBlank() }.joinToString(". ")

    /** The value of one label, with its percentage in a pie. */
    fun note(index: Int): String = shown(values[index]) + if (!pie) "" else
        " (" + "%.1f".format(java.util.Locale.ROOT, shares()[index] * PERCENT) + "%)"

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
        private const val PERCENT = 100
        private const val MAX_SLICES = 8

        fun parse(text: String): ChartSpec? = runCatching {
            val json = JSONObject(text.trim())
            val labels = json.getJSONArray("labels")
            val values = json.getJSONArray("values")
            val count = labels.length()
            if (count == 0 || count != values.length() || count > MAX_POINTS) return null
            val numbers = (0 until count).map { values.getDouble(it) }
            if (numbers.any { !it.isFinite() }) return null
            val pie = json.optString("type") == "pie"
            if (pie && !oneWhole(numbers)) return null
            ChartSpec(json.optString("type") == "line", json.optString("title").take(MAX_TITLE),
                (0 until count).map { labels.optString(it).take(if (pie) MAX_TITLE else MAX_LABEL) }, numbers, pie)
        }.getOrNull()

        /** A circle shows parts of one whole: a few numbers, none below zero, not all zero. */
        private fun oneWhole(parts: List<Double>) = parts.size <= MAX_SLICES && parts.all { it >= 0 } && parts.sum() > 0

        fun shown(value: Double): String =
            if (value == Math.rint(value) && Math.abs(value) < WHOLE_LIMIT) value.toLong().toString()
            else "%.2f".format(java.util.Locale.ROOT, value)
    }
}

/** Draws [spec] as bars or a line, with the labels under it and the values in a row of their own. */
@Composable
internal fun chartView(spec: ChartSpec) {
    val color = MaterialTheme.colorScheme.primary
    val axis = MaterialTheme.colorScheme.outline
    val fractions = spec.fractions()
    val base = spec.baseline()
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics { contentDescription = spec.spoken() }) {
        if (spec.title.isNotBlank()) Text(spec.title, style = MaterialTheme.typography.titleSmall)
        if (spec.pie) { pieView(spec); return@Column }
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

private const val FULL_CIRCLE = 360f
private const val TOP = -90f

/** The colours of the slices, in order; each is also named by its square in the list beside the circle. */
@Composable
private fun sliceColors(): List<Color> = listOf(EaglePalette.Cyan, EaglePalette.Amber, EaglePalette.Green,
    EaglePalette.Violet, EaglePalette.Red, EaglePalette.Subtle, EaglePalette.Sky, EaglePalette.Outline)

@Composable
private fun pieView(spec: ChartSpec) {
    val colors = sliceColors()
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(132.dp)) {
            var start = TOP
            spec.shares().forEachIndexed { index, share ->
                drawArc(colors[index], start, share * FULL_CIRCLE, useCenter = true)
                start += share * FULL_CIRCLE
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            spec.labels.forEachIndexed { index, label ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(colors[index]))
                    Text(label + ": " + spec.note(index), Modifier.padding(start = 6.dp),
                        style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Content))
                }
            }
        }
    }
}
