package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.components.ChartSpec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfChartTest {
    @Test fun anArabicChartIsReadFromTheRight() {
        assertTrue(PdfChart.fromRight(ChartSpec(false, "", listOf("كانون", "Feb"), listOf(1.0, 2.0))))
        assertFalse(PdfChart.fromRight(ChartSpec(false, "Sales", listOf("Jan"), listOf(1.0))))
    }
}
