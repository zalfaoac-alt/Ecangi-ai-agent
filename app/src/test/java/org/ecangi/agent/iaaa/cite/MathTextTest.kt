package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Test

class MathTextTest {
    @Test fun fractionsRootsAndPowers() {
        assertEquals("(a)/(b)", MathText.simplify("\\frac{a}{b}"))
        assertEquals("√(x)", MathText.simplify("\\sqrt{x}"))
        assertEquals("x²", MathText.simplify("x^2"))
        assertEquals("x^(a+b)", MathText.simplify("x^{a+b}"))
    }

    @Test fun signsAndGreekLetters() {
        assertEquals("2 × π ≤ ∞", MathText.simplify("2 \\times \\pi \\leq \\infty"))
    }

    @Test fun formulasInsideFormulasAreReadFromTheInsideOut() {
        assertEquals("(-b ± √(b² - 4ac))/(2a)", MathText.simplify("\\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}"))
        assertEquals("³√(x)", MathText.simplify("\\sqrt[3]{x}"))
        assertEquals("x₁ + xₙ", MathText.simplify("x_1 + x_{n}"))
        assertEquals("Σᵢ₌₁^N i", MathText.simplify("\\sum_{i=1}^{N} i"))
    }

    @Test fun noCommandSignIsLeftOnTheScreen() {
        listOf("E = mc^2", "\\text{السرعة} = \\frac{d}{t}", "\\int_0^\\infty e^{-x}\\,dx = 1",
            "a \\in A \\Rightarrow b", "\\unknown{x}")
            .forEach { formula -> assertEquals(formula, 0, MathText.simplify(formula).count { it in "\\{}" }) }
        assertEquals("السرعة = (d)/(t)", MathText.simplify("\\text{السرعة} = \\frac{d}{t}"))
        assertEquals("a ∈ A ⇒ b", MathText.simplify("a \\in A \\Rightarrow b"))
    }

    @Test fun simpleFormulasAreReadAndMoneyStaysMoney() {                     // TXT-15
        fun read(text: String) = MarkdownLite.plain(MarkdownLite.inline(text))
        assertEquals("x+1=2", read("\$x+1=2\$"))
        assertEquals("let x be 2y = 3a - 4", read("let \$x\$ be \$2y = 3a - 4\$"))
        assertEquals("xᵢ and x₁₂", read("\$x_i\$ and \$x_{12}\$"))
        listOf("\$5 and \$10", "\$5-\$10", "from \$5+\$3 to \$20", "\$HOME=/usr\$", "US\$ 5, CA\$ 7",
            "\$5M/\$7M").forEach {
            assertEquals(it, read(it))
        }
    }
}
