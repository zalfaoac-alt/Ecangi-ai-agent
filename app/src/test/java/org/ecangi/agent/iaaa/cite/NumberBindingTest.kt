package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** C5 Batch 2, AUD-02 (helper level): the operation, its direction and its operands are bound to the sentence. */
class NumberBindingTest {
    private fun m(shown: String, sentence: String, vararg quoted: String) =
        NumberMatch.match(shown, sentence, quoted.toSet(), 2)

    @Test fun growthIsRelativeChangeNotARatio() {
        assertEquals(NumberMatch.Kind.CALCULATED, m("25", "Revenue grew 25% from 120 to 150.", "120", "150"))
        assertNull("125% is the ratio, not the growth", m("125", "Revenue grew 125% from 120 to 150.", "120", "150"))
        assertEquals("a share without a change word", NumberMatch.Kind.CALCULATED,
            m("75", "The first year was 75% of the second.", "120", "160"))
    }

    @Test fun directionBindsTheSign() {
        assertEquals(NumberMatch.Kind.CALCULATED, m("18", "Sales fell 18% to 123.", "150", "123"))
        assertNull("a rise is not a fall", m("18", "Sales rose 18% this year.", "150", "123"))
        assertEquals(NumberMatch.Kind.CALCULATED, m("35", "Revenue increased by 35 million.", "120", "155"))
    }

    @Test fun namedOperandsAreTheOperands() {
        assertNull("the sentence names 100 and 125: 75 (=175-100) is not their difference",
            m("75", "Revenue rose from 100 to 125, a gain of 75.", "100", "125", "175"))
        assertEquals(NumberMatch.Kind.CALCULATED, m("25", "Revenue rose from 100 to 125, a gain of 25.", "100", "125",
            "175"))
    }
}
