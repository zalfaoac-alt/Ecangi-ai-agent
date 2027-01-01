package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SheetShapesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun request(price: String, name: String = "أسعار") = DocumentRequestTest.parseTable("xlsx",
        """{"sheets":[{"name":"$name","header":["المادة","السعر"],"rows":[["زيت",$price]]},{"name":"Two","rows":[[true]]}]}""")

    @Test fun theFileMustHoldExactlyWhatWasAsked() {
        val file = folder.newFile("a.xlsx")
        OoxmlDocuments.write(request("7.5"), file)
        assertEquals(2, DocumentChecks.verify(request("7.5"), file, null) { 0 }.size)
        listOf(request("7.6"), request("7.5", name = "Prices"), request("\"7.5\"")).forEach { other ->
            assertThrows(IllegalArgumentException::class.java) { DocumentChecks.verify(other, file, null) { 0 } }
        }
    }
}
