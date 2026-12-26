package org.ecangi.agent.iaaa.cite

/** TXT-15: a LaTeX formula as readable text: fractions, roots, powers, indices, Greek letters and common signs. */
object MathText {
    private val SYMBOLS = mapOf(
        "\\times" to "×", "\\cdot" to "·", "\\div" to "÷", "\\pm" to "±", "\\mp" to "∓",
        "\\leq" to "≤", "\\le" to "≤", "\\geq" to "≥", "\\ge" to "≥", "\\neq" to "≠", "\\ne" to "≠",
        "\\approx" to "≈", "\\equiv" to "≡", "\\propto" to "∝", "\\infty" to "∞", "\\degree" to "°", "\\circ" to "°",
        "\\alpha" to "α", "\\beta" to "β", "\\gamma" to "γ", "\\delta" to "δ", "\\epsilon" to "ε", "\\varepsilon" to "ε",
        "\\zeta" to "ζ", "\\eta" to "η", "\\theta" to "θ", "\\kappa" to "κ", "\\lambda" to "λ", "\\mu" to "μ",
        "\\nu" to "ν", "\\xi" to "ξ", "\\pi" to "π", "\\rho" to "ρ", "\\sigma" to "σ", "\\tau" to "τ", "\\phi" to "φ",
        "\\varphi" to "φ", "\\chi" to "χ", "\\psi" to "ψ", "\\omega" to "ω", "\\Gamma" to "Γ", "\\Delta" to "Δ",
        "\\Theta" to "Θ", "\\Lambda" to "Λ", "\\Pi" to "Π", "\\Sigma" to "Σ", "\\Phi" to "Φ", "\\Psi" to "Ψ",
        "\\Omega" to "Ω", "\\sum" to "Σ", "\\prod" to "Π", "\\int" to "∫", "\\partial" to "∂", "\\nabla" to "∇",
        "\\rightarrow" to "→", "\\to" to "→", "\\Rightarrow" to "⇒", "\\implies" to "⇒", "\\leftarrow" to "←",
        "\\Leftrightarrow" to "⇔", "\\iff" to "⇔", "\\in" to "∈", "\\notin" to "∉", "\\subset" to "⊂", "\\subseteq" to "⊆",
        "\\cup" to "∪", "\\cap" to "∩", "\\emptyset" to "∅", "\\forall" to "∀", "\\exists" to "∃", "\\land" to "∧",
        "\\lor" to "∨", "\\neg" to "¬", "\\ldots" to "…", "\\dots" to "…", "\\cdots" to "⋯",
        "\\log" to "log", "\\ln" to "ln", "\\sin" to "sin", "\\cos" to "cos", "\\tan" to "tan", "\\lim" to "lim",
        "\\min" to "min", "\\max" to "max", "\\exp" to "exp", "\\left" to "", "\\right" to "", "\\quad" to "  "
    )
    private val HIGH = "0123456789+-=()n".zip("⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿ").toMap()
    private val LOW = "0123456789+-=()aeoxijn".zip("₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₒₓᵢⱼₙ").toMap()
    private val FRAC = Regex("\\\\[dt]?frac\\{([^{}]*)\\}\\{([^{}]*)\\}")
    private val SQRT = Regex("\\\\sqrt(?:\\[([^\\]{}]*)])?\\{([^{}]*)\\}")
    private val WORDS = Regex("\\\\(?:text|mathrm|mathbf|mathit|operatorname|mathbb|mathcal|boxed|bar|vec|hat)\\{([^{}]*)\\}")
    private val HIGH_BRACED = Regex("\\^\\{([^{}]*)\\}")
    private val HIGH_SINGLE = Regex("\\^([0-9A-Za-z+-])")
    private val LOW_BRACED = Regex("_\\{([^{}]*)\\}")
    private val LOW_SINGLE = Regex("_([0-9A-Za-z])")
    private val COMMAND = Regex("\\\\([A-Za-z]+)")
    private val SPACING = Regex("\\\\[,;:! ]")
    private const val DEEPEST = 12

    fun simplify(latex: String): String {
        var out = SPACING.replace(latex.trim(), " ").replace("\\%", "%").replace("\\\\", "; ").replace("&", "")
        var before = ""
        var round = 0
        // From the innermost braces outwards, so a root inside a fraction is read too.
        while (out != before && round++ < DEEPEST) {
            before = out
            out = WORDS.replace(out) { it.groupValues[1] }
            out = SQRT.replace(out) { small(it.groupValues[1], HIGH, "") + "√(" + it.groupValues[2] + ")" }
            out = FRAC.replace(out) { "(${it.groupValues[1]})/(${it.groupValues[2]})" }
            out = HIGH_BRACED.replace(out) { small(named(it.groupValues[1]), HIGH, "^") }
            out = LOW_BRACED.replace(out) { small(named(it.groupValues[1]), LOW, "_") }
        }
        out = HIGH_SINGLE.replace(out) { small(it.groupValues[1], HIGH, "^") }
        out = LOW_SINGLE.replace(out) { small(it.groupValues[1], LOW, "_") }
        return named(out).replace("{", "").replace("}", "").replace(Regex(" {3,}"), "  ").trim()
    }

    /** Whole commands only: \in is not read inside \infty. */
    private fun named(text: String): String = COMMAND.replace(text) { SYMBOLS[it.value] ?: it.groupValues[1] }

    private fun small(text: String, signs: Map<Char, Char>, mark: String): String = when {
        text.isNotEmpty() && text.all { it in signs } -> text.map { signs.getValue(it) }.joinToString("")
        text.isEmpty() -> ""
        text.length == 1 -> mark + text
        else -> "$mark($text)"
    }
}
