package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalculatorSpecTest {
    private val price = """{"title":"السعر","inputs":[
        {"name":"price","label":"السعر","value":"100"},{"name":"tax","label":"الضريبة %","value":11}],
        "results":[{"label":"المجموع","formula":"price*(1+tax/100)"},
        {"label":"الحصة","formula":"(price*tax/100)/(price*(1+tax/100))","percent":true},
        {"label":"الأعلى","formula":"=MAX(price, tax)"}]}"""

    @Test fun eagleComputesEveryResultFromTheNumbersHeTypes() {
        val spec = checkNotNull(CalculatorSpec.parse(price))
        assertEquals(listOf("111", "9.9%", "100"), spec.compute(listOf("100", "11")))
        assertEquals(listOf("2220", "9.9%", "2000"), spec.compute(listOf("2,000", "١١")))
        assertEquals("1.6005", spec.compute(listOf("1.5", "6,7")).first())
    }

    @Test fun aMissingNumberOrAZeroDivisorShowsNoResultInsteadOfAWrongOne() {
        val spec = checkNotNull(CalculatorSpec.parse(price))
        assertEquals(listOf(null, null, null), spec.compute(listOf("", "11")))
        assertEquals(listOf("0", null, "11"), spec.compute(listOf("0", "11")))
    }

    @Test fun aFormulaThatCannotBeComputedStaysCode() {
        fun one(formula: String) =
            """{"inputs":[{"name":"x","value":"1"}],"results":[{"label":"r","formula":"$formula"}]}"""
        listOf("", "{}", one("x+y"), one("x+"), one("open(x)"), one("x;x"),
            """{"inputs":[{"name":"x y"}],"results":[{"label":"r","formula":"1"}]}""",
            """{"inputs":[{"name":"x"},{"name":"x"}],"results":[{"label":"r","formula":"x"}]}""").forEach {
            assertNull(it, CalculatorSpec.parse(it))
        }
    }

    @Test fun numbersAreReadAsPeopleWriteThem() {
        assertEquals("1234.5", CalculatorSpec.number("1,234.5")?.toPlainString())
        assertEquals("12.5", CalculatorSpec.number("١٢٫٥")?.toPlainString())
        assertEquals("-3", CalculatorSpec.number(" -3 ")?.toPlainString())
        assertNull(CalculatorSpec.number("ten"))
        assertNull(CalculatorSpec.number("1e400000000"))
    }
}
