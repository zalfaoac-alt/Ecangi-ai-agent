package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SheetChartTest {
    @get:Rule val folder = TemporaryFolder()

    private fun request(chart: String, value: String = "7") = DocumentRequestTest.parseTable("xlsx",
        """{"header":["الشهر","البيع","الربح"],"rows":[["كانون",$value,{"formula":"=B2*2"}],["شباط",5,{"formula":"=B3*2"}]],"chart":$chart}""")

    @Test fun theChartTakesItsNumbersFromTheCellsAndTheComputedFormulas() {
        val asked = request("""{"type":"bar","title":"نتائج","labels":"A","values":["B","C"]}""")
        val spec = asked.sheets.single().chart!!.spec
        assertEquals(listOf("كانون", "شباط"), spec.labels)
        assertEquals(listOf(14.0, 10.0), spec.more.single().values)
        val file = folder.newFile("a.xlsx")
        OoxmlDocuments.write(asked, file)
        DocumentChecks.verify(asked, file, null) { 0 }
        assertThrows(IllegalArgumentException::class.java) {
            DocumentChecks.verify(request("""{"type":"line","title":"نتائج","values":["B","C"]}"""), file, null) { 0 }
        }
    }

    @Test fun wordsOrAMissingColumnAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { request("""{"values":["A"]}""") }
        assertThrows(IllegalArgumentException::class.java) { request("""{"values":["Z"]}""") }
    }
}
