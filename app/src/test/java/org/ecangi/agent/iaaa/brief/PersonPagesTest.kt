package org.ecangi.agent.iaaa.brief

import java.io.File
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PersonPagesTest {
    @get:Rule val temp = TemporaryFolder()
    private val pages by lazy { PersonPages(File(temp.root, PersonPages.FILE_NAME)) }
    @Test fun aCopyAddsWhatIsMissingAndRemovedMeansRemoved() {
        pages.keep(PersonPage("A", listOf("B"), "x", 1))
        assertEquals(1, pages.mergeFrom(listOf(PersonPage("b", emptyList(), "older", 0), PersonPage("C", emptyList(),
            "y", 1))))
        assertEquals(pages.all(), PersonPages.decode(JSONArray(PersonPages.encode(pages.all()).toString())))
        assertTrue(pages.remove("b"))
        assertEquals(listOf("C"), pages.all().map { it.name })
    }
}
