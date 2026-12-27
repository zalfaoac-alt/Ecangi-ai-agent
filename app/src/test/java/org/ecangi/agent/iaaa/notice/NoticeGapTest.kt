package org.ecangi.agent.iaaa.notice

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeGapTest {
    private val day = 24 * 3_600_000L

    @Test fun aGapKeepsItsFirstMomentAndClosesOnlyWhenEverythingIsWritten() {
        assertEquals(5L, NoticeGap.next(0, recorded = false, here = false, now = 5))
        assertEquals(5L, NoticeGap.next(5, recorded = false, here = true, now = 9))
        assertEquals(0L, NoticeGap.next(5, recorded = true, here = true, now = 9))
        assertEquals(0L, NoticeGap.next(0, recorded = true, here = false, now = 9))
    }

    @Test fun whatAnEarlierRunLostIsStillSaidThoughLaterWritesSucceed() {
        assertEquals(5L, NoticeGap.next(5, recorded = true, here = false, now = 6 * day))
        assertEquals(0L, NoticeGap.next(5, recorded = true, here = false, now = 8 * day))
    }

    @Test fun heIsToldOnlyWhenSomethingIsMissing() = speaking("ar") {
        assertNull(NoticeWords.gap(0))
        assertTrue(NoticeWords.gap(day).orEmpty().startsWith("السجل ناقص منذ"))
    }
}
