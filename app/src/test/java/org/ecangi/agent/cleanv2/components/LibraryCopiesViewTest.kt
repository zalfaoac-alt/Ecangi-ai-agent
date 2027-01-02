package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.library.LibraryRoom
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryCopiesViewTest {
    @Test fun anOfferSaysHowMuchAndWhatStays() {
        val pages = LibraryCopyWords.offer(LibraryRoom.Offer(LibraryRoom.Way.PAGES, setOf("a", "b"), 5L * 1024 * 1024))
        assertTrue("2 researches, 5 MB" in pages && "stay" in pages)
        assertTrue("trash" in LibraryCopyWords.offer(LibraryRoom.Offer(LibraryRoom.Way.OLD, setOf("a"), 1)))
    }
}
