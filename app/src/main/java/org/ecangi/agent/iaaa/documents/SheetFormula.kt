package org.ecangi.agent.iaaa.documents

import java.math.BigDecimal

/**
 * A cell the caller marked as a formula, e.g. {"formula":"=(C2-B2)/B2","percent":true}. Plain text that merely starts
 * with "=" stays text, so words copied from a page or a file can never become a formula. [value] is computed by Eagle,
 * so the file shows a result in every viewer and a formula that cannot be computed is refused before anything is saved.
 */
internal data class SheetFormula(val text: String, val percent: Boolean, val value: BigDecimal = BigDecimal.ZERO) {
    /** What a reader sees where formulas do not exist (a preview, plain text). */
    val shown: String get() = if (percent) ShownNumber.text(value.movePointRight(2), 1).let {
        if ('^' in it) it else BigDecimal(it).stripTrailingZeros().toPlainString() } + "%" else value.toPlainString()

    companion object {
        private const val MAX_LENGTH = 500

        fun of(raw: String, percent: Boolean): SheetFormula {
            val body = raw.trim().removePrefix("=").trim()
            require(body.isNotEmpty() && body.length <= MAX_LENGTH) { "معادلة فارغة أو طويلة جدًا" }
            return SheetFormula(body, percent)
        }

        /** The same rows with every formula computed. */
        fun computed(rows: List<List<Any>>): List<List<Any>> {
            val math = SheetMath(rows)
            return rows.mapIndexed { r, row ->
                row.mapIndexed { c, cell -> if (cell is SheetFormula) cell.copy(value = math.result(c, r)) else cell }
            }
        }
    }
}
