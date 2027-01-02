package org.ecangi.agent.iaaa.notice

import org.junit.Assert.assertEquals
import org.junit.Test

class NoticeRedressTest {
    private fun row(id: Int, state: NoticeState = NoticeState.POSTED) =
        NoticeLedger.Row("k$id", NoticeKind.TASKS, id, "m", state, 1, token = "t$id")

    @Test fun onlyWhatWasOnTheScreenAndStillWaitsComesBack() {
        val rows = listOf(row(1), row(2), row(3, NoticeState.OPENED))
        assertEquals(setOf("t1"), NoticeRedress.waiting(rows, setOf(1, 3, 9).map { NoticeIdentity.of("k$it", it) }
            .toSet()))
        assertEquals(emptySet<String>(), NoticeRedress.waiting(rows, emptySet()))
    }
}
