package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SheetMathTest {
    private fun value(formula: String): String {
        val rows = listOf(listOf<Any>("n", 10, 4, ""), listOf<Any>("m", 5.5, true, SheetFormula.of(formula, false)))
        return (SheetFormula.computed(rows)[1][3] as SheetFormula).value.toPlainString()
    }

    @Test fun arithmeticFollowsTheUsualOrder() {
        assertEquals("18", value("=B1+C1*2"))
        assertEquals("28", value("=(B1+C1)*2"))
        assertEquals("-3", value("-(B1-C1)/2"))
        assertEquals("5", value("B1*50%"))
        assertEquals("2.5", value("\$B\$1 / C1"))
    }

    @Test fun functionsReadRangesAndIgnoreWords() {
        assertEquals("15.5", value("=SUM(A1:B2)"))
        assertEquals("7.75", value("=average(B1:B2)"))
        assertEquals("2", value("=COUNT(A1:B2)"))
        assertEquals("10", value("=MAX(B1:B2,3)"))
        assertEquals("4", value("=MIN(B1:C1)"))
        assertEquals("3.33", value("=ROUND(B1/3;2)"))
        assertEquals("6", value("=ABS(C1-B1)"))
    }

    @Test fun ifComputesOnlyTheChosenSide() {
        assertEquals("0", value("=IF(D1=0,0,B1/D1)"))
        assertEquals("2.5", value("=IF(C1<>0,B1/C1,MAX(1,2))"))
        assertEquals("1", value("=B1>=C1"))
    }

    @Test fun loopsAndNonsenseAreRefused() {
        listOf("=D2", "=D2+1", "=B1 C1", "=SUM(B2:B1)", "=A1", "=Z1", "=ROUND(1,99)", "=IF(1,2)", "=1+").forEach {
            assertThrows(it, IllegalArgumentException::class.java) { value(it) }
        }
    }

    private fun number(formula: String) = (SheetFormula.computed(listOf(listOf<Any>(SheetFormula.of(formula, false))))
        .single().single() as SheetFormula).value.toPlainString()

    /** Dot, 63accf68: fifteen digits as a spreadsheet keeps them, whatever the size; a division leaves no dust behind.
     * */
    @Test fun numbersKeepTheirDigitsAndNotTheirDust() {
        assertEquals("0.333333333333333", number("1/3"))
        assertEquals("1", number("1/3*3"))
        assertEquals("0", number("1-1/3*3"))
        assertEquals("0.0000000000001", number("0.0000000000001"))
        assertEquals("2", number("1/(0.0000000000005*1000000000000)"))
        assertEquals("0.3", number("0.1+0.2"))
    }

    @Test fun bothSidesOfAnIfMustBeWrittenRight() {
        assertEquals("2", number("IF(1,2,1/0)"))
        assertEquals("2", number("IF(1,2,IF(0,1/0,SUM(A9:B12)/0))"))
        listOf("IF(1,2,1+)", "IF(0,1+,2)", "IF(1,2,NOPE(1))", "IF(1,2,(3)", "IF(1,2,ROUND(1))", "IF(1,2,3,4)").forEach {
            org.junit.Assert.assertThrows(it, IllegalArgumentException::class.java) { number(it) }
        }
    }
}
