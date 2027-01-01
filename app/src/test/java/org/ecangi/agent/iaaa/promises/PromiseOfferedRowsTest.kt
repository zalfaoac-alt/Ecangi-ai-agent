package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PromiseOfferedRowsTest {
    @Test fun schemaNeverTreatsAnInvalidListAsAnEmptySuccessfulScan() {
        assertEquals(emptyList<PromiseOfferedRows.Offered>(), PromiseOfferedRows.parse("""{"promises":[]}"""))
        assertThrows(IllegalArgumentException::class.java) {
            PromiseOfferedRows.parse(
                """{"promises":[{"sourceMessageId":"m","what":"text","due":false,"evidenceQuote":"text"}]}"""
            )
        }
    }
}
