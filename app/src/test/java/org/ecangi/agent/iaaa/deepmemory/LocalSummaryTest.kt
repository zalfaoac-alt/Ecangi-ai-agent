package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSummaryTest {
    @Test fun keepsDecisionsDatesAndAmountsWordForWord() {
        val s = LocalSummary.summarize(null, listOf("user" to "بدي اعمل دراسة جدوى لمستودع", "assistant" to "تمام",
            "user" to "قررت نستأجر 500 متر بزوق مصبح. شو رأيك بالطقس؟", "user" to "الميزانية 20000 دولار"))
        assertTrue(s.contains("بدي اعمل دراسة جدوى لمستودع"))
        assertTrue(s.contains("قررت نستأجر 500 متر بزوق مصبح.")); assertTrue(s.contains("20000"))
        assertFalse(s.contains("شو رأيك بالطقس"))
        assertFalse(s.contains("تمام"))   // only the owner's own sentences
    }

    @Test fun staysWithinItsLimit() {
        val many = (1..200).map { "user" to "قررت الخطوة رقم $it اليوم" }
        assertTrue(LocalSummary.summarize(null, many).length <= LocalSummary.MAX)
    }
}
