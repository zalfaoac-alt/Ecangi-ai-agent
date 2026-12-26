package org.ecangi.agent.cleanv2.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size as ComposeSize

/** Pure placing of the boxes: every row is centred, boxes of one row stand side by side. */
internal object DiagramPlan {
    data class Size(val width: Int, val height: Int)

    fun place(rows: List<Int>, sizes: List<Size>, sideGap: Int, rowGap: Int): Pair<Size, List<Rect>> {
        val byRow = rows.indices.groupBy { rows[it] }.toSortedMap()
        val widths = byRow.mapValues { (_, boxes) -> boxes.sumOf { sizes[it].width } + sideGap * (boxes.size - 1) }
        val width = widths.values.max()
        val found = arrayOfNulls<Rect>(rows.size)
        var top = 0
        byRow.forEach { (row, boxes) ->
            var left = (width - widths.getValue(row)) / 2
            boxes.forEach { box ->
                val size = sizes[box]
                found[box] = Rect(Offset(left.toFloat(), top.toFloat()),
                    ComposeSize(size.width.toFloat(), size.height.toFloat()))
                left += size.width + sideGap
            }
            top += boxes.maxOf { sizes[it].height } + rowGap
        }
        return Size(width, top - rowGap) to found.map { requireNotNull(it) }
    }
}
