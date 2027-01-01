package org.ecangi.agent.iaaa.documents

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import org.ecangi.agent.cleanv2.components.ChartSpec

/** Draws a chart on paper with every label and number, starting at zero, in the order his language is read. */
internal class PdfChart(private val spec: ChartSpec, private val canvas: Canvas, private val area: RectF) {
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = SMALL }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rtl = fromRight(spec)

    fun draw() = if (spec.pie) pie() else bars()

    private fun x(from: Float) = if (rtl) area.right - from else area.left + from

    private fun centered(text: String, x: Float, y: Float, room: Float) {
        val shown = TextUtils.ellipsize(text, words, room, TextUtils.TruncateAt.END).toString()
        words.textAlign = Paint.Align.CENTER
        canvas.drawText(shown, x, y, words)
    }

    private fun bars() {
        val names = if (spec.more.isEmpty()) emptyList() else spec.series.map { it.name }
        val floor = area.bottom - ROW * (if (names.isEmpty()) 1 else 2)
        val roof = area.top + ROW
        val slot = area.width() / spec.labels.size
        fun y(share: Float) = floor - ROW - (floor - ROW - roof) * share
        val zero = y(spec.baseline())
        fill.color = GREY
        fill.strokeWidth = 1f
        canvas.drawLine(area.left, zero, area.right, zero, fill)
        spec.series.forEachIndexed { row, series -> row(row, series, spec.fractions(series.values).map(::y), slot, zero) }
        spec.labels.forEachIndexed { i, label -> centered(label, x(slot * (i + HALF)), floor, slot - GAP) }
        names.forEachIndexed { i, name -> named(i, name, area.width() / names.size * (i + HALF), area.bottom, area.width() / names.size) }
    }

    private fun row(row: Int, series: ChartSpec.Series, tops: List<Float>, slot: Float, zero: Float) {
        val bar = slot * SHARE / spec.series.size
        val places = tops.indices.map { i ->
            x(slot * (i + HALF) + if (spec.line) 0f else bar * (row - (spec.series.size - 1) * HALF))
        }
        fill.color = COLORS[row]
        fill.strokeWidth = 2f
        tops.forEachIndexed { i, top ->
            if (!spec.line) canvas.drawRect(places[i] - bar / 2, minOf(top, zero), places[i] + bar / 2, maxOf(top, zero), fill)
            else {
                if (i > 0) canvas.drawLine(places[i - 1], tops[i - 1], places[i], top, fill)
                canvas.drawCircle(places[i], top, DOT, fill)
            }
            val below = top > zero
            centered(ChartSpec.shown(series.values[i]), places[i], top + if (below) SMALL else -GAP, if (spec.line) slot else bar + GAP)
        }
    }

    private fun named(at: Int, name: String, from: Float, y: Float, room: Float) {
        fill.color = COLORS[at]
        val middle = x(from)
        val half = minOf(words.measureText(name), room - ROW) / 2 + GAP
        canvas.drawRect(middle - half - SMALL, y - SMALL, middle - half, y, fill)
        centered(name, middle, y, room - ROW)
    }

    private fun pie() {
        val side = area.height() - ROW
        val left = if (rtl) area.right - side else area.left
        val circle = RectF(left, area.top + GAP, left + side, area.top + GAP + side)
        var start = TOP
        words.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
        spec.shares().forEachIndexed { i, share ->
            fill.color = COLORS[i]
            canvas.drawArc(circle, start, share * FULL, true, fill)
            start += share * FULL
            val y = area.top + ROW * (i + 1)
            val at = x(side + ROW)
            canvas.drawRect(minOf(at, at + sign() * SMALL), y - SMALL, maxOf(at, at + sign() * SMALL), y, fill)
            canvas.drawText(TextUtils.ellipsize(spec.labels[i] + ": " + spec.note(i), words, area.width() - side - 2 * ROW,
                TextUtils.TruncateAt.END).toString(), at + sign() * ROW, y, words)
        }
    }

    private fun sign() = if (rtl) -1 else 1

    companion object {
        /** An Arabic chart is read from the right, like its page. */
        fun fromRight(spec: ChartSpec) = OoxmlDocuments.containsArabic((spec.labels + spec.title).joinToString(" "))

        private const val SMALL = 9f
        private const val ROW = 16f
        private const val GAP = 3f
        private const val HALF = 0.5f
        private const val SHARE = 0.7f
        private const val DOT = 2.5f
        private const val TOP = -90f
        private const val FULL = 360f
        private const val GREY = 0xFF808080.toInt()
        private val COLORS = listOf(0xFF0369A1, 0xFFEA580C, 0xFF16A34A, 0xFF7C3AED, 0xFFDC2626, 0xFF64748B, 0xFF0EA5E9, 0xFFCA8A04)
            .map { it.toInt() }
    }
}
