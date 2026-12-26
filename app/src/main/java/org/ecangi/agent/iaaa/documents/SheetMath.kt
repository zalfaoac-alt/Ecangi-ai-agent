package org.ecangi.agent.iaaa.documents

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale

/** Computes the small, safe part of spreadsheet formulas: numbers, cells, ranges, + - * / %, comparisons, functions. */
internal class SheetMath(private val rows: List<List<Any>>) {
    private val open = HashSet<Pair<Int, Int>>()
    private val done = HashMap<Pair<Int, Int>, BigDecimal>()

    /** The number in a zero-based cell; an empty cell counts as zero, words do not count as numbers. */
    fun cell(column: Int, row: Int): BigDecimal {
        val at = column to row
        val content = requireNotNull(rows.getOrNull(row)?.getOrNull(column)) { OUTSIDE }
        return when (content) {
            is SheetFormula -> done[at] ?: compute(content, at)
            is Number -> BigDecimal(content.toString())
            is Boolean -> if (content) BigDecimal.ONE else BigDecimal.ZERO
            else -> {
                require(content.toString().isBlank()) { "المعادلة تشير إلى خلية فيها نص، لا رقم" }
                BigDecimal.ZERO
            }
        }
    }

    /** What is written into the file: the fifteen digits a spreadsheet keeps, however small the number is. */
    fun result(column: Int, row: Int): BigDecimal = cell(column, row).round(WRITTEN).stripTrailingZeros()

    private fun compute(formula: SheetFormula, at: Pair<Int, Int>): BigDecimal {
        require(open.size < MAX_DEPTH && open.add(at)) { "المعادلات تدور في حلقة" }
        try {
            val found = Reader(formula.text).all()
            require(found.signum() == 0 || found.precision() - found.scale() in -LARGEST..LARGEST) { "نتيجة المعادلة رقم أكبر أو أصغر مما تحمله الجداول" }
            return found.also { done[at] = it }
        } finally {
            open.remove(at)
        }
    }

    private fun range(from: Pair<Int, Int>, to: Pair<Int, Int>): List<BigDecimal> {
        require(to.first >= from.first && to.second >= from.second) { "نطاق غير صحيح في المعادلة" }
        require(to.second < rows.size) { OUTSIDE }
        return (from.second..to.second).flatMap { r -> (from.first..to.first).mapNotNull { c -> numberOrNull(c, r) } }
    }

    private fun numberOrNull(column: Int, row: Int): BigDecimal? = when (rows[row].getOrNull(column)) {
        is SheetFormula, is Number -> cell(column, row)
        else -> null
    }

    private inner class Reader(source: String) {
        private val tokens = TOKEN.findAll(source).map { it.value }.toList().also { found ->
            require(found.joinToString("") == source.filterNot { it.isWhitespace() }) { UNSUPPORTED }
        }
        private var at = 0
        /** Reading the side of an IF that was not chosen: its writing must be right, its numbers do not matter. */
        private var unused = 0

        fun all(): BigDecimal = comparison().also { require(at == tokens.size) { UNSUPPORTED } }

        private fun take(vararg wanted: String): String? = tokens.getOrNull(at)?.takeIf { it in wanted }?.also { at++ }

        private fun comparison(): BigDecimal {
            val left = sum()
            val sign = take("=", "<>", "<=", ">=", "<", ">") ?: return left
            val order = left.compareTo(sum())
            val holds = when (sign) {
                "=" -> order == 0
                "<>" -> order != 0
                "<=" -> order <= 0
                ">=" -> order >= 0
                "<" -> order < 0
                else -> order > 0
            }
            return if (holds) BigDecimal.ONE else BigDecimal.ZERO
        }

        private fun sum(): BigDecimal {
            var total = product()
            while (true) total = when (take("+", "-")) {
                "+" -> sum(total, product())
                "-" -> sum(total, product().negate())
                else -> return total
            }
        }

        /** 1-1/3*3 is zero: what only the cut-off digits of a division leave behind is not a number. */
        private fun sum(a: BigDecimal, b: BigDecimal): BigDecimal {
            val total = a.add(b)
            val cut = maxOf(a.precision(), b.precision()) >= MathContext.DECIMAL128.precision
            return if (cut && total.abs() < a.abs().movePointLeft(CUT)) BigDecimal.ZERO else total
        }

        private fun product(): BigDecimal {
            var total = signed()
            while (true) total = when (take("*", "/")) {
                "*" -> total.multiply(signed(), MathContext.DECIMAL128)
                "/" -> {
                    val by = signed().let { if (unused > 0) BigDecimal.ONE else it }
                    require(by.signum() != 0) { "المعادلة تقسم على صفر" }
                    total.divide(by, MathContext.DECIMAL128)
                }
                else -> return total
            }
        }

        private fun signed(): BigDecimal = when (take("-", "+")) {
            "-" -> signed().negate()
            "+" -> signed()
            else -> atom().let { if (take("%") != null) it.movePointLeft(2) else it }
        }

        private fun atom(): BigDecimal {
            val token = tokens.getOrNull(at++) ?: throw IllegalArgumentException(UNSUPPORTED)
            return when {
                token == "(" -> comparison().also { close() }
                token[0].isDigit() || token[0] == '.' -> BigDecimal(token)
                tokens.getOrNull(at) == "(" -> function(token.uppercase(Locale.ROOT))
                else -> address(token).let { (c, r) -> if (unused > 0) BigDecimal.ZERO else cell(c, r) }
            }
        }

        private fun close() = require(take(")") != null) { UNSUPPORTED }

        private fun function(name: String): BigDecimal {
            at++
            if (name == "IF") return choice()
            val given = ArrayList<BigDecimal>()
            var count = 0
            do { given += argument(); count++ } while (take(",", ";") != null)
            close()
            require(SheetFunctions.accepts(name, count)) { UNSUPPORTED }
            if (unused > 0) return BigDecimal.ZERO
            return SheetFunctions.apply(name, given) ?: throw IllegalArgumentException(UNSUPPORTED)
        }

        /** Only the chosen side is computed, so IF(B2=0,0,C2/B2) works on an empty row. */
        private fun choice(): BigDecimal {
            val holds = comparison().signum() != 0
            require(take(",", ";") != null) { UNSUPPORTED }
            val first = if (holds) comparison() else checked()
            require(take(",", ";") != null) { UNSUPPORTED }
            val second = if (holds) checked() else comparison()
            close()
            return if (holds) first else second
        }

        private fun checked(): BigDecimal {
            unused++
            return try { comparison() } finally { unused-- }
        }

        private fun argument(): List<BigDecimal> {
            if (tokens.getOrNull(at + 1) != ":") return listOf(comparison())
            val from = address(tokens[at])
            at += 2
            val to = address(tokens.getOrNull(at++).orEmpty())
            return if (unused > 0) listOf(BigDecimal.ZERO) else range(from, to)
        }
    }

    companion object {
        private val WRITTEN = MathContext(15)
        private const val LARGEST = 307
        private const val CUT = 30
        private const val MAX_DEPTH = 64
        private const val LETTERS = 26
        private const val OUTSIDE = "المعادلة تشير إلى خلية خارج الجدول"
        private const val UNSUPPORTED = "معادلة غير مدعومة: استعمل الخلايا والأرقام و + - * / و SUM و AVERAGE " +
            "و MIN و MAX و COUNT و ABS و ROUND و IF"
        private val TOKEN = Regex("\\$?[A-Za-z]{1,8}\\$?\\d*|\\d+(?:\\.\\d+)?|\\.\\d+|<>|<=|>=|[-+*/%()=<>,;:]")
        private val ADDRESS = Regex("\\$?([A-Za-z]{1,3})\\$?([1-9]\\d{0,4})")

        /** "C2" to column 2, row 1. */
        internal fun address(token: String): Pair<Int, Int> {
            val parts = requireNotNull(ADDRESS.matchEntire(token)) { UNSUPPORTED }.groupValues
            val letters = parts[1].uppercase(Locale.ROOT)
            val column = letters.fold(0) { sum, letter -> sum * LETTERS + (letter - 'A' + 1) } - 1
            return column to parts[2].toInt() - 1
        }
    }
}

internal object SheetFunctions {
    private const val MAX_DECIMALS = 10
    private val ANY = setOf("SUM", "COUNT", "MIN", "MAX", "AVERAGE")

    /** The name is known and has as many parts as it needs. */
    fun accepts(name: String, count: Int): Boolean = name in ANY && count > 0 || name == "ABS" && count == 1 || name == "ROUND" && count == 2

    fun apply(name: String, given: List<BigDecimal>): BigDecimal? = when (name) {
        "SUM" -> total(given)
        "COUNT" -> BigDecimal(given.size)
        "MIN" -> given.minOrNull() ?: BigDecimal.ZERO
        "MAX" -> given.maxOrNull() ?: BigDecimal.ZERO
        "AVERAGE" -> {
            require(given.isNotEmpty()) { "لا أرقام لحساب المعدّل" }
            total(given).divide(BigDecimal(given.size), MathContext.DECIMAL128)
        }
        "ABS" -> given.singleOrNull()?.abs()
        "ROUND" -> given.takeIf { it.size == 2 && it[1].toInt() in 0..MAX_DECIMALS }
            ?.let { it[0].setScale(it[1].toInt(), RoundingMode.HALF_UP) }
        else -> null
    }

    private fun total(given: List<BigDecimal>) = given.fold(BigDecimal.ZERO) { sum, next -> sum.add(next) }
}
