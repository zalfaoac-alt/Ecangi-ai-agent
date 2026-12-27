package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ChartViewTest {
    @Test fun aChartInWordsLosesNoNumberUnitOrSource() = assertEquals(
        "Sales\n- a: x 1, y 3\n- USD · Invoices",
        VisualBlock.inWords("```chart\n{\"title\":\"Sales\",\"labels\":[\"a\"],\"series\":[{\"name\":\"x\",\"values\":[1]}," +
            "{\"name\":\"y\",\"values\":[3]}],\"unit\":\"USD\",\"source\":\"Invoices\"}\n```"))

    /** ACC-03, Dot 63accf68: the number on each of the eight colours, by day and by night. */
    @Test fun theNumberOnEverySliceCanBeRead() {
        try {
            for (night in listOf(false, true)) {
                EaglePalette.dark = night
                for (ground in sliceColors()) {
                    val ink = inkOn(ground, EaglePalette.Panel, EaglePalette.Ink)
                    org.junit.Assert.assertTrue("$ground night=$night ${contrast(ink, ground)}",
                        contrast(ink, ground) >= 4.5f)
                }
            }
        } finally { EaglePalette.dark = false }
    }
}
