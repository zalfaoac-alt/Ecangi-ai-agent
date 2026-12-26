package org.ecangi.agent.cleanv2.components

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import kotlin.math.cos
import kotlin.math.sin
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
import androidx.compose.ui.graphics.luminance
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
    if (spec.more.isNotEmpty()) spec.series.forEachIndexed { at, row -> legend(colors[at], at, row.name) }
    val number = sliceNumbers()
    Column(Modifier.horizontalScroll(rememberScrollState()).width(wide.dp)) {
        Canvas(Modifier.fillMaxWidth().height(160.dp).padding(vertical = 8.dp)) { chart(spec, colors, axis, number) }
        chartRow(spec.labels)
        spec.series.forEach { row -> chartRow(row.values.map(ChartSpec::shown)) }
    }
}

/** The drawing starts on the side where the words start, so every bar stands over its own label. */
private fun DrawScope.chart(spec: ChartSpec, colors: List<Color>, axis: Color, number: SliceNumbers) {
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
            if (spec.more.isNotEmpty()) points.lastOrNull()?.let { with(number) { draw(row, it, colors[row]) } }
        } else tops.forEachIndexed { i, y ->
            val middle = place(slot * (i + CENTER) + bar * (row - (spec.series.size - 1) * CENTER))
            drawRect(colors[row], Offset(middle - bar / 2, minOf(y, zeroY)), Size(bar, Math.abs(zeroY - y)))
            if (spec.more.isNotEmpty()) with(number) { draw(row, Offset(middle, zeroY), colors[row]) }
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
private fun legend(color: Color, at: Int, words: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.background(color).padding(horizontal = 5.dp)) {
            Text("${at + 1}", color = inkOn(color, MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.onSurface), style = MaterialTheme.typography.labelSmall)
        }
        Text(words, Modifier.padding(start = 6.dp),
            style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Content))
    }
}

/** ACC-04: the number of a slice or a row, written on its colour here and in the list, so colour is never the only sign. */
private class SliceNumbers(private val measurer: TextMeasurer, private val style: TextStyle, private val inks: Pair<Color, Color>) {
    fun DrawScope.draw(at: Int, middle: Offset, ground: Color) {
        val words = measurer.measure("${at + 1}", style.copy(color = inkOn(ground, inks.first, inks.second)))
        val corner = middle - Offset(words.size.width / 2f, words.size.height / 2f)
        val left = corner.x.coerceIn(0f, maxOf(0f, size.width - words.size.width))
        val top = corner.y.coerceIn(0f, maxOf(0f, size.height - words.size.height))
        drawRect(ground, Offset(left, top), Size(words.size.width.toFloat(), words.size.height.toFloat()))
        drawText(words, topLeft = Offset(left, top))
    }
}

@Composable
private fun sliceNumbers() = SliceNumbers(rememberTextMeasurer(), MaterialTheme.typography.labelSmall,
    MaterialTheme.colorScheme.surface to MaterialTheme.colorScheme.onSurface)

/** ACC-03: of two inks, the one that is easier to read on [ground]. */
internal fun inkOn(ground: Color, one: Color, other: Color): Color =
    if (contrast(one, ground) >= contrast(other, ground)) one else other

private const val GLARE = 0.05f
internal fun contrast(a: Color, b: Color): Float {
    val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
    return (light + GLARE) / (dark + GLARE)
}

private const val FULL_CIRCLE = 360f
private const val NUMBER_AT = 0.7f
private const val NARROW_SLICE = 0.05f
private const val TOP = -90f

/** The colours of the slices, in order; each is also named by its square in the list beside the circle. */
internal fun sliceColors(): List<Color> = listOf(EaglePalette.Cyan, EaglePalette.Amber, EaglePalette.Green,
    EaglePalette.Violet, EaglePalette.Red, EaglePalette.Subtle, EaglePalette.Sky, EaglePalette.Outline)

@Composable
private fun pieView(spec: ChartSpec) {
    val colors = sliceColors()
    val number = sliceNumbers()
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(132.dp)) {
            var start = TOP
            spec.shares().forEachIndexed { index, share ->
                drawArc(colors[index], start, share * FULL_CIRCLE, useCenter = true)
                val angle = Math.toRadians((start + share * FULL_CIRCLE / 2).toDouble())
                val reach = size.minDimension / 2 * NUMBER_AT
                if (share >= NARROW_SLICE) with(number) {
                    draw(index, center + Offset((reach * cos(angle)).toFloat(), (reach * sin(angle)).toFloat()), colors[index])
                }
                start += share * FULL_CIRCLE
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            spec.labels.forEachIndexed { index, label ->
                legend(colors[index], index, label + ": " + spec.note(index))
            }
        }
    }
}
