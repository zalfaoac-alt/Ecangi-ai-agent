package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.library.LibraryRow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryScreenTest {
    private val row = LibraryRow("a", 1_700_000_000_000, "q", "w", true, "", "", false, 1, 1)

    @Test fun theLineSaysTheProjectAndWhetherSomethingIsMissing() {
        assertFalse("not all" in libraryLine(row))
        assertTrue("not all" in libraryLine(row.copy(complete = false)))
        assertTrue("Farm" in libraryLine(row.copy(project = "Farm")))
    }
}
