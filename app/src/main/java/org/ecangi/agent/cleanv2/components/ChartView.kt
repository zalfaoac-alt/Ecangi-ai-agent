package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private const val CENTER = 0.5f
private const val POINT_RADIUS = 6f
private const val LINE_WIDTH = 4f
private const val BAR_SHARE = 0.7f
private const val NARROWEST_SLOT = 52
private const val SIDES = 48

/** Draws [spec] as bars, lines or a circle, with its labels, its numbers, and the unit and source of the numbers. */
@Composable
internal fun chartView(spec: ChartSpec) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("eagle-chart")
        .semantics { contentDescription = spec.spoken() }) {
        if (spec.title.isNotBlank()) Text(spec.title, style = MaterialTheme.typography.titleSmall
            .copy(textDirection = TextDirection.Content))
        if (spec.pie) pieView(spec) else barsOrLines(spec)
        if (spec.footnote().isNotEmpty()) Text(spec.footnote(), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Content))
    }
}

/** Many points do not get thinner than a number can be read: the chart then moves sideways under the finger. */
@Composable
private fun barsOrLines(spec: ChartSpec) {
    val colors = if (spec.more.isEmpty()) listOf(MaterialTheme.colorScheme.primary) else sliceColors()
    val axis = MaterialTheme.colorScheme.outline
    val room = LocalConfiguration.current.screenWidthDp - SIDES
    val wide = (spec.labels.size * NARROWEST_SLOT).coerceAtLeast(room)
    if (spec.more.isNotEmpty()) spec.series.forEachIndexed { at, row -> legend(colors[at], row.name) }
    Column(Modifier.horizontalScroll(rememberScrollState()).width(wide.dp)) {
        Canvas(Modifier.fillMaxWidth().height(160.dp).padding(vertical = 8.dp)) { chart(spec, colors, axis) }
        chartRow(spec.labels)
        spec.series.forEach { row -> chartRow(row.values.map(ChartSpec::shown)) }
    }
}

/** The drawing starts on the side where the words start, so every bar stands over its own label. */
private fun DrawScope.chart(spec: ChartSpec, colors: List<Color>, axis: Color) {
    val slot = size.width / spec.labels.size
    val zeroY = size.height * (1f - spec.baseline())
    fun place(x: Float) = if (layoutDirection == LayoutDirection.Rtl) size.width - x else x
    drawLine(axis, Offset(0f, zeroY), Offset(size.width, zeroY))
    val bar = slot * BAR_SHARE / spec.series.size
    spec.series.forEachIndexed { row, series ->
        val tops = spec.fractions(series.values).map { size.height * (1f - it) }
        if (spec.line) {
            val points = tops.mapIndexed { i, y -> Offset(place(slot * (i + CENTER)), y) }
            points.zipWithNext().forEach { (a, b) -> drawLine(colors[row], a, b, strokeWidth = LINE_WIDTH) }
            points.forEach { drawCircle(colors[row], POINT_RADIUS, it) }
        } else tops.forEachIndexed { i, y ->
            val middle = place(slot * (i + CENTER) + bar * (row - (spec.series.size - 1) * CENTER))
            drawRect(colors[row], Offset(middle - bar / 2, minOf(y, zeroY)), Size(bar, Math.abs(zeroY - y)))
        }
    }
}

@Composable
private fun chartRow(cells: List<String>) {
    Row(Modifier.fillMaxWidth()) {
        cells.forEach {
            Text(it, Modifier.weight(1f).padding(horizontal = 2.dp), textAlign = TextAlign.Center, maxLines = 2,
                style = MaterialTheme.typography.labelSmall, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun legend(color: Color, words: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color))
        Text(words, Modifier.padding(start = 6.dp),
            style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Content))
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
                legend(colors[index], label + ": " + spec.note(index))
            }
        }
    }
}
