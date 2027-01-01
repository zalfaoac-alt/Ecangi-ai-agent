package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeLedger
import org.ecangi.agent.iaaa.notice.NoticeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeSettingsScreenTest {
    private fun row(at: Long, state: NoticeState = NoticeState.POSTED) =
        NoticeLedger.Row("k$at", NoticeKind.TASKS, 1, "m", state, at, title = "private words", body = "private words")

    @Test fun theLatestComeFirstWithTheirOutcomeAndWithoutTheirWords() = speaking("ar") {
        val lines = recentNotices((1L..20L).map { row(it * 60_000) } + row(0, NoticeState.OPENED))
        assertEquals(15, lines.size)
        assertTrue(lines.first().startsWith("نتائج المهام الطويلة"))
        assertTrue(lines.none { it.contains("private") })
        assertTrue(recentNotices(listOf(row(1, NoticeState.OPENED))).single().endsWith("فتحته"))
    }
}
