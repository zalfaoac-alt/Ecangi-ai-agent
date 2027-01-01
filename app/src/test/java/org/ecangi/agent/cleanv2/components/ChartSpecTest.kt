package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartSpecTest {
    @Test fun aWellFormedBlockParsesIntoABarOrLineChart() {
        val bar = ChartSpec.parse("""{"type":"bar","title":"Sales","labels":["a","b"],"values":[1,2.5]}""")!!
        assertFalse(bar.line)
        assertEquals(listOf("a", "b"), bar.labels)
        assertEquals(listOf(1.0, 2.5), bar.values)
        assertTrue(ChartSpec.parse("""{"type":"line","labels":["x"],"values":[3]}""")!!.line)
    }

    @Test fun anythingBrokenIsNotAChartSoItStaysCode() {
        listOf("not json", "{}", """{"labels":[],"values":[]}""", """{"labels":["a"],"values":[1,2]}""",
            """{"labels":["a"],"values":["x"]}""", """{"labels":["a"],"values":[1e999]}""").forEach {
            assertNull(it, ChartSpec.parse(it))
        }
        val many = (1..25).joinToString(",")
        val names = many.split(",").joinToString(",") { "\"$it\"" }
        assertNull(ChartSpec.parse("""{"labels":[$names],"values":[$many]}"""))
    }

    @Test fun longLabelsAndTitlesAreCut() {
        val spec = ChartSpec.parse("""{"title":"${"t".repeat(200)}","labels":["${"l".repeat(100)}"],"values":[1]}""")!!
        assertEquals(80, spec.title.length)
        assertEquals(40, spec.labels.single().length)
        assertNotNull(spec)
    }

    @Test fun fractionsPlaceZeroInsideTheRange() {
        val spec = ChartSpec(false, "", listOf("a", "b", "c"), listOf(-5.0, 0.0, 5.0))
        assertEquals(listOf(0f, 0.5f, 1f), spec.fractions())
        assertEquals(0.5f, spec.baseline())
        val positive = ChartSpec(false, "", listOf("a", "b"), listOf(2.0, 4.0))
        assertEquals(listOf(0.5f, 1f), positive.fractions())
        assertEquals(0f, positive.baseline())
        assertEquals(listOf(0f), ChartSpec(false, "", listOf("a"), listOf(0.0)).fractions())
    }

    @Test fun aPieShowsPartsOfOneWholeAndRefusesWhatIsNotOne() {
        val pie = ChartSpec.parse("""{"type":"pie","title":"T","labels":["a","b"],"values":[3,1]}""")!!
        assertTrue(pie.pie)
        assertEquals(listOf(0.75f, 0.25f), pie.shares())
        assertEquals("T. a: 3 (75.0%). b: 1 (25.0%)", pie.spoken())
        assertNull(ChartSpec.parse("""{"type":"pie","labels":["a","b"],"values":[3,-1]}"""))
        assertNull(ChartSpec.parse("""{"type":"pie","labels":["a"],"values":[0]}"""))
        val nine = (1..9).joinToString(",")
        assertNull(ChartSpec.parse("""{"type":"pie","labels":[$nine],"values":[$nine]}"""))
    }

    @Test fun valuesAreShownWithoutNeedlessDecimals() {
        assertEquals("3", ChartSpec.shown(3.0))
        assertEquals("2.50", ChartSpec.shown(2.5))
        assertEquals("-4", ChartSpec.shown(-4.0))
    }

    @Test fun severalRowsOfNumbersShareOneScaleAndSayTheirNamesUnitAndSource() {
        val spec = ChartSpec.parse("""{"labels":["a","b"],"series":[{"name":"2025","values":[1,2]},{"name":"2026","values":[4,-4]}],
            "unit":"USD","source":"Invoices"}""")!!
        assertEquals(listOf(0.625f, 0.75f), spec.fractions())
        assertEquals(0.5f, spec.baseline())
        assertEquals("a: 2025 1, 2026 4. b: 2025 2, 2026 -4. USD · Invoices", spec.spoken())
        assertNull("rows without names cannot be told apart",
            ChartSpec.parse("""{"labels":["a"],"series":[{"values":[1]},{"values":[2]}]}"""))
        assertNull(ChartSpec.parse("""{"type":"pie","labels":["a"],"series":[{"name":"x","values":[1]},{"name":"y","values":[2]}]}"""))
        assertNull(ChartSpec.parse("""{"labels":["a","b"],"series":[{"name":"x","values":[1]}]}"""))
    }
}
