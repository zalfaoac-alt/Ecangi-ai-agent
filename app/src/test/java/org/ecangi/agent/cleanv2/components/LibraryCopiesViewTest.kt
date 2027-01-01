package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.library.LibraryBackup
import org.ecangi.agent.iaaa.library.LibraryCopies
import org.ecangi.agent.iaaa.library.LibraryCopies.Trouble
import org.ecangi.agent.iaaa.library.LibraryRoom
import org.junit.Assert.*
import org.junit.Test

class LibraryCopiesViewTest {
    private fun state(ok: Long = 1, outside: Boolean = true, trouble: Trouble? = null) =
        LibraryCopyWords.state(LibraryCopies.State(ok, 2, outside, trouble, 0))

    @Test fun everyStateIsSaidPlainlyAndACopyInsideEagleIsNeverCalledSafe() {
        val all = listOf(state(), state(ok = 0), state(outside = false)) + Trouble.entries.map { state(trouble = it) }
        assertEquals(all.size, all.distinct().size)
        assertTrue("only inside Eagle" in state(outside = false))
        assertTrue("still there" in state(trouble = Trouble.PHONE_FULL))
    }

    @Test fun aTrialThatLostSomethingIsNotCalledASuccess() {
        assertTrue("succeeded" in LibraryCopyWords.trial(3, 3))
        assertFalse("succeeded" in LibraryCopyWords.trial(2, 3))
        assertTrue("damaged" in LibraryCopyWords.restored(LibraryBackup.Restored(1, 2, 1)))
        assertFalse("damaged" in LibraryCopyWords.restored(LibraryBackup.Restored(1, 2, 0)))
        assertTrue("No library copy" in LibraryCopyWords.restored(null))
    }

    @Test fun anOfferSaysHowMuchAndWhatStays() {
        val pages = LibraryCopyWords.offer(LibraryRoom.Offer(LibraryRoom.Way.PAGES, setOf("a", "b"), 5L * 1024 * 1024))
        assertTrue("2 researches, 5 MB" in pages && "stay" in pages)
        assertTrue("trash" in LibraryCopyWords.offer(LibraryRoom.Offer(LibraryRoom.Way.OLD, setOf("a"), 1)))
    }

    @Test fun anEmptyLibraryProvesNothingAndAnIncompleteCopyIsNamed() {
        assertFalse("succeeded" in LibraryCopyWords.trial(0, 0))
        val partial = LibraryCopyWords.restored(LibraryBackup.Restored(11, 22, 0, partial = true))
        assertTrue("incomplete" in partial)
        assertTrue("what came back is named before what was there: $partial", partial.indexOf("11") in 0 until partial.indexOf("22"))   // Dot M14
    }
}
