package org.ecangi.agent.cognitive

import org.junit.Assert.*
import org.junit.Test

class AuthorizedFolderClassificationTest {
    @Test fun suggestionsUseOnlyMimeAndFilenameNotInventedVision() {
        assertEquals("Pictures",
            AuthorizedFolderClassification.category("image/png", "family.png"))
        assertEquals("PDF", AuthorizedFolderClassification.category("application/pdf", "bill.pdf"))
        assertEquals("Spreadsheets",
            AuthorizedFolderClassification.category("application/octet-stream", "stock.xlsx"))
        assertEquals("Videos",
            AuthorizedFolderClassification.category("video/mp4", "trip.mp4"))
        assertEquals("Other",
            AuthorizedFolderClassification.category("application/octet-stream", "unknown.dat"))
    }

    @Test fun ownerSelectedFolderNamesRejectTraversalAndControlChars() {
        assertTrue(SafFolderPolicy.safeFolderName("Receipts 2026"))
        assertFalse(SafFolderPolicy.safeFolderName("../outside"))
        assertFalse(SafFolderPolicy.safeFolderName(" folder "))
        assertFalse(SafFolderPolicy.safeFolderName("bad\\folder"))
    }
}
