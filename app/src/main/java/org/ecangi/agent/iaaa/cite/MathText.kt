package org.ecangi.agent.iaaa.cite

/** Turns a simple LaTeX formula into readable text: fractions, roots, powers, Greek letters and common signs. */
object MathText {
    private val SYMBOLS = mapOf(
        "\\times" to "×", "\\cdot" to "·", "\\div" to "÷", "\\pm" to "±",
        "\\leq" to "≤", "\\geq" to "≥", "\\neq" to "≠",
        "\\approx" to "≈", "\\infty" to "∞", "\\pi" to "π", "\\alpha" to "α", "\\beta" to "β", "\\gamma" to "γ",
        "\\delta" to "δ", "\\theta" to "θ", "\\lambda" to "λ", "\\mu" to "μ", "\\sigma" to "σ", "\\sum" to "Σ",
        "\\rightarrow" to "→", "\\to" to "→", "\\%" to "%"
    )
    private val SUPERSCRIPT = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', 'n' to 'ⁿ'
    )
    private val FRAC = Regex("\\\\frac\\{([^{}]*)}\\{([^{}]*)}")
    private val SQRT = Regex("\\\\sqrt\\{([^{}]*)}")
    private val POWER_BRACED = Regex("\\^\\{([^{}]*)}")
    private val POWER_SINGLE = Regex("\\^([0-9n+-])")

    fun simplify(latex: String): String {
        var out = latex.trim()
        out = FRAC.replace(out) { "(${it.groupValues[1]})/(${it.groupValues[2]})" }
        out = SQRT.replace(out) { "√(${it.groupValues[1]})" }
        out = POWER_BRACED.replace(out) { power(it.groupValues[1]) }
        out = POWER_SINGLE.replace(out) { power(it.groupValues[1]) }
        SYMBOLS.entries.sortedByDescending { it.key.length }.forEach { (k, v) -> out = out.replace(k, v) }
        return out.replace("{", "").replace("}", "").replace("_", "")
    }

    private fun power(exponent: String): String =
        if (exponent.all { it in SUPERSCRIPT }) {
            exponent.map { SUPERSCRIPT.getValue(it) }.joinToString("")
        } else {
            "^($exponent)"
        }
}
