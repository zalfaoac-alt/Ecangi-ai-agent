package org.ecangi.agent.iaaa.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryRoomTest {
    private val day = 86_400_000L
    private fun row(id: String, at: Long, usedAt: Long = 0, uses: Int = 0, pages: Int = 10) =
        ResearchLibrary.row(LibraryFixture.item(id, at), 5, pages).copy(usedAt = usedAt, uses = uses)

    @Test fun onlyWhatNobodyTouchedForLongIsProposed() {
        val now = 1000 * day
        val offers = LibraryRoom.offers(listOf(row("new", now - day), row("read", day, usedAt = now - day, uses = 1),
            row("quarter", now - 100 * day), row("ancient", day), row("bare", day, pages = 0)), now)
        assertEquals(setOf("quarter", "ancient"), offers.single { it.way == LibraryRoom.Way.PAGES }.ids)
        assertEquals(setOf("ancient", "bare"), offers.single { it.way == LibraryRoom.Way.OLD }.ids)
        assertEquals(20L, offers.first().chars)
        assertTrue(LibraryRoom.offers(listOf(row("new", now)), now).isEmpty())
    }

    @Test fun heIsAskedOnlyWhenRoomIsShortAndNotEveryDay() {
        val mb = 1024L * 1024
        assertTrue(LibraryRoom.asks(100 * mb, 50 * mb, 0, 5 * day))
        assertFalse("room enough", LibraryRoom.asks(5000 * mb, 50 * mb, 0, 5 * day))
        assertFalse("the library is not the reason", LibraryRoom.asks(100 * mb, mb, 0, 5 * day))
        assertFalse(LibraryRoom.asks(100 * mb, 50 * mb, 4 * day, 5 * day))
        assertTrue(LibraryRoom.asks(100 * mb, 50 * mb, 4 * day, 40 * day))
    }
}
