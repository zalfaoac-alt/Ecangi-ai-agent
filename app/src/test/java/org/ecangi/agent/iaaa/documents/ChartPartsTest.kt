package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.components.ChartSpec
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartPartsTest {
    @Test fun aWorkbookChartPointsAtItsOwnCells() {
        val chart = ChartSpec(true, "نمو", listOf("كانون", "شباط"), listOf(1.5, -2.0), name = "بيع")
        val xml = ChartParts.xml(chart, ChartParts.Source("O'Neil", "A", listOf("C")))
        listOf("<c:lineChart>", "'O''Neil'!\$C\$2:\$C\$3".replace("'", "&apos;"), "<c:v>-2</c:v>", "<c:v>بيع</c:v>",
            "rtl=\"1\"")
            .forEach { assertTrue("$it in $xml", it in xml) }
    }
}
