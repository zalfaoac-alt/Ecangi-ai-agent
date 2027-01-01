package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

private const val BOX_DP = 132
private const val SCREEN_MARGIN_DP = 48
private const val HEAD = 14f
private const val LINE = 3f

/** Draws [spec] as boxes and arrows; a wide one scrolls sideways. A screen reader hears it as sentences. */
@Composable
internal fun diagramView(spec: DiagramSpec) {
    var boxes by remember(spec) { mutableStateOf<List<Rect>>(emptyList()) }
    val rows = remember(spec) { spec.rows() }
    val measurer = rememberTextMeasurer()
    val line = MaterialTheme.colorScheme.primary
    val words = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant,
        background = MaterialTheme.colorScheme.background, textDirection = TextDirection.Content)
    val widest = (LocalConfiguration.current.screenWidthDp - SCREEN_MARGIN_DP).coerceAtLeast(BOX_DP)
    val alone = rows.groupingBy { it }.eachCount().values.max() == 1
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("eagle-diagram")
        .semantics(mergeDescendants = false) { contentDescription = spec.spoken() }) {
        if (spec.title.isNotBlank()) Text(spec.title, style = MaterialTheme.typography.titleSmall
            .copy(textDirection = TextDirection.Content))
        Layout(content = { spec.nodes.forEach { diagramBox(it) } },
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(8.dp).drawBehind {
                if (boxes.size == spec.nodes.size) spec.edges.forEach { arrow(it, boxes, line, measurer, words) }
            }) { measurables, _ ->
            val limit = (if (alone) minOf(widest, BOX_DP * 2) else BOX_DP).dp.roundToPx()
            val placeables = measurables.map { it.measure(Constraints(maxWidth = limit)) }
            val loops = if (spec.edges.any { rows[it.to] <= rows[it.from] }) 40.dp.roundToPx() else 0
            val (size, places) = DiagramPlan.place(rows, placeables.map { DiagramPlan.Size(it.width, it.height) },
                20.dp.roundToPx(), 44.dp.roundToPx())
            if (boxes != places) boxes = places
            layout(size.width + loops, size.height) {
                placeables.forEachIndexed { i, box -> box.place(places[i].left.toInt(), places[i].top.toInt()) }
            }
        }
    }
}

@Composable
private fun diagramBox(node: DiagramSpec.Node) {
    val shape = if (node.decision) CutCornerShape(14.dp) else RoundedCornerShape(10.dp)
    Box(Modifier.background(MaterialTheme.colorScheme.primaryContainer, shape)
        .border(1.dp, MaterialTheme.colorScheme.primary, shape).padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center) {
        Text(node.text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onPrimaryContainer,
            style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content))
    }
}

/** Down to a later row in a straight line; back to an earlier one around the right side. */
private fun DrawScope.arrow(
    edge: DiagramSpec.Edge, boxes: List<Rect>, color: Color, measurer: TextMeasurer, words: TextStyle
) {
    val from = boxes[edge.from]
    val to = boxes[edge.to]
    val middle: Offset
    if (to.top >= from.bottom) {
        val start = from.bottomCenter
        val end = to.topCenter
        drawLine(color, start, end, strokeWidth = LINE)
        head(end, end - start, color)
        middle = (start + end) / 2f
    } else {
        val side = size.width - LINE
        val path = Path().apply {
            moveTo(from.right, from.center.y); lineTo(side, from.center.y)
            lineTo(side, to.center.y); lineTo(to.right, to.center.y)
        }
        drawPath(path, color, style = Stroke(LINE))
        head(to.centerRight, Offset(-1f, 0f), color)
        middle = Offset(side, (from.center.y + to.center.y) / 2f)
    }
    if (edge.text.isBlank()) return
    val shown = measurer.measure(edge.text, words, maxLines = 1,
        constraints = Constraints(maxWidth = BOX_DP.dp.roundToPx()))
    val left = (middle.x - shown.size.width / 2f).coerceIn(0f, maxOf(0f, size.width - shown.size.width))
    drawText(shown, topLeft = Offset(left, middle.y - shown.size.height / 2f))
}

private fun DrawScope.head(tip: Offset, along: Offset, color: Color) {
    val length = along.getDistance()
    if (length == 0f) return
    val unit = along / length
    val back = tip - unit * HEAD
    val side = Offset(-unit.y, unit.x) * (HEAD / 2f)
    drawPath(Path().apply {
        moveTo(tip.x, tip.y)
        (back + side).let { lineTo(it.x, it.y) }; (back - side).let { lineTo(it.x, it.y) }; close()
    }, color)
}
