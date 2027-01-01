package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.cite.WesternDigits
import org.ecangi.agent.iaaa.documents.SheetFormula
import org.ecangi.agent.iaaa.documents.ShownNumber
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

/**
 * A small calculator inside an answer: a fenced block named "calculator" holding {"title":…,
 * "inputs":[{"name":"price","label":"Price","value":100}],"results":[{"label":"Total","formula":"price*(1+tax/100)",
 * "percent":false}]}. He changes the numbers; Eagle's own spreadsheet arithmetic computes, never the model.
 */
internal data class CalculatorSpec(val title: String, val inputs: List<Input>, val results: List<Result>) {
    data class Input(val name: String, val label: String, val value: String)
    data class Result(val label: String, val formula: String, val percent: Boolean)

    /** One line per result for the numbers he typed; null where there is no answer (no number, a zero divisor). */
    fun compute(typed: List<String>): List<String?> {
        val numbers = typed.map { number(it) }
        if (numbers.any { it == null }) return results.map { null }
        return results.map { result -> runCatching {
            val cells = numbers.filterNotNull() + SheetFormula.of(result.formula, result.percent)
            (SheetFormula.computed(listOf(cells)).single().last() as SheetFormula).let {
                if (it.percent) it.shown
                else ShownNumber.text(it.value, DECIMALS).let { words -> if ('^' in words) words
                    else BigDecimal(words).stripTrailingZeros().toPlainString() }
            }
        }.getOrNull() }
    }

    companion object {
        const val MAX_ROWS = 12
        private const val MAX_LABEL = 60
        private const val DECIMALS = 4
        private const val MAX_DIGITS = 18
        private const val LETTERS = 26
        private val PLAIN = Regex("-?\\d*\\.?\\d+")   // no exponents: "1e400000000" would fill the phone's memory
        private val NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

        /** A number as he may type it: Arabic digits, a comma for the decimals or between thousands. */
        fun number(typed: String): BigDecimal? {
            val western = WesternDigits.of(typed).trim().replace("٫", ".").replace("٬", "").replace(" ", "")
            val plain = if (Regex("-?\\d{1,3}(,\\d{3})+(\\.\\d+)?").matches(western)) western.replace(",", "")
                else western.replace(',', '.')
            return plain.takeIf { it.length <= MAX_DIGITS && PLAIN.matches(it) }?.toBigDecimalOrNull()
        }

        private fun column(index: Int): String = ('A' + index % LETTERS).toString()

        fun parse(text: String): CalculatorSpec? = runCatching {
            val json = JSONObject(text.trim())
            val inputs = json.getJSONArray("inputs").objects().map {
                Input(it.getString("name"), it.optString("label").ifBlank { it.getString("name") }.take(MAX_LABEL),
                    it.optString("value"))
            }
            val names = inputs.map { it.name }
            require(inputs.size in 1..MAX_ROWS && names.toSet().size == names.size && names.all(NAME::matches))
            val results = json.getJSONArray("results").objects().map {
                Result(it.getString("label").take(MAX_LABEL), cells(it.getString("formula"), names),
                    it.optBoolean("percent"))
            }
            require(results.size in 1..MAX_ROWS)
            val spec = CalculatorSpec(json.optString("title").take(ChartSpec.MAX_TITLE), inputs, results)
            // Every formula must work with some ordinary numbers, or the block stays plain text.
            spec.takeIf { it.compute(inputs.indices.map { i -> (i + 1).toString() }).none { shown -> shown == null } ||
                it.compute(inputs.map { i -> i.value }).none { shown -> shown == null } }
        }.getOrNull()

        /** The names of the inputs become the cells of one spreadsheet row. */
        private fun cells(formula: String, names: List<String>): String = NAME.replace(formula) { word ->
            val at = names.indexOf(word.value)
            if (at < 0) word.value else column(at) + "1"
        }

        private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    }
}
