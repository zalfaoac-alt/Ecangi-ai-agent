package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ChartViewTest {
    @Test fun aChartInWordsLosesNoNumberUnitOrSource() = assertEquals(
        "Sales\n- a: x 1, y 3\n- USD · Invoices",
        VisualBlock.inWords("```chart\n{\"title\":\"Sales\",\"labels\":[\"a\"],\"series\":[{\"name\":\"x\",\"values\":[1]}," +
            "{\"name\":\"y\",\"values\":[3]}],\"unit\":\"USD\",\"source\":\"Invoices\"}\n```"))
}
