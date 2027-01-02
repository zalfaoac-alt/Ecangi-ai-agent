package org.ecangi.agent.iaaa.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LibraryItemTest {
    @Test fun everyFieldSurvivesTheStore() {
        val item = LibraryFixture.item("a", 7, "سؤال", "جواب \"مقتبس\"\n", true).copy(project = "مشروع", chat = "chat")
        assertEquals(item, LibraryCodec.item(LibraryCodec.item(item)))
        val pages = listOf(LibraryFixture.page("نص"), LibraryFixture.page("", "s2"))
        assertEquals(pages, LibraryCodec.pages(LibraryCodec.pages(pages)))
        val row = ResearchLibrary.row(item, 3, 4).copy(usedAt = 5, uses = 6, trashedAt = 8, part = 9)
        assertEquals(listOf(row), LibraryList.rows(LibraryList.rows(listOf(row))))
        assertEquals(7L, row.size)
    }

    @Test fun aDamagedEntryIsRefusedAndNeverReadAsEmpty() {
        assertThrows(IllegalArgumentException::class.java) { LibraryCodec.item("{") }
    }
}
