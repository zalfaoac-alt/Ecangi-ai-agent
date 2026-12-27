package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.components.ChartSpec
import org.junit.Assert.assertThrows
import org.junit.Test
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

class ChartVerifierTest {
    private val chart = ChartSpec(false, "Sales", listOf("a", "b"), listOf(1.0, 2.5), name = "2025",
        more = listOf(ChartSpec.Series("2026", listOf(3.0, 4.0))))

    private fun root(xml: String) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true }.newDocumentBuilder()
        .parse(InputSource(StringReader(xml))).documentElement

    @Test fun onlyTheAskedNumbersNamesAndKindAreAccepted() {
        val xml = ChartParts.xml(chart)
        ChartVerifier.check(root(xml), chart)
        listOf("<c:v>2.5</c:v>" to "<c:v>25</c:v>", "2026" to "2027", "<a:t>Sales</a:t>" to "<a:t>Sale</a:t>",
            "barChart" to "lineChart",
            "<c:v>a</c:v>" to "<c:v>x</c:v>").forEach { (from, to) ->
            assertThrows(from, IllegalArgumentException::class.java) {
                ChartVerifier.check(root(xml.replace(from, to)), chart) }
        }
    }
}
