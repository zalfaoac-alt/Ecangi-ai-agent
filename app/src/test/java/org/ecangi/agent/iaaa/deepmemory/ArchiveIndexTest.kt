package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArchiveIndexTest {
    @Test fun normalizedMultilingualTermsAreDeduplicatedAndSafelyQuoted() {
        assertEquals(listOf("école","ابحاث"),ArchiveQuery.words("ÉCOLE école أبحاث ابحاث"))
        assertEquals("\"école\" OR \"ابحاث\"",ArchiveQuery.match("ÉCOLE école أبحاث ابحاث"))
        assertNull(ArchiveQuery.match("!!!"))
    }
    @Test fun queryIsBoundedToSixteenDistinctLiteralTerms() {
        val input = (0..29).joinToString(" ") { "fixture$it" }
        val expected = (0..15).joinToString(" OR ") { "\"fixture$it\"" }
        assertEquals(expected,ArchiveQuery.match(input))
    }
}
