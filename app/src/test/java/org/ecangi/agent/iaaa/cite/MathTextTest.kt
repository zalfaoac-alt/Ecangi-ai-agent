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
}
