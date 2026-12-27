package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, 26 Dec 2026: a window with code and numbers is not acceptable, for this tool or any other. */
class ApprovalWordsTest {
    private val code = Regex("[{}\\[\\]\"]|_")

    @Test fun aToolNobodyDescribedStillReadsAsPlainLines() {
        val shown = ApprovalWords.lines("""{"title":"تقرير","new_field":{"when":"2026-12-27T09:00","urgent":true},
            "files":["a.pdf","b.pdf"],"rows":[{"name":"سامر","days":3}],"pairs":[["أ","ب"]],"empty":null}""", true)!!
        assertFalse(shown, code.containsMatchIn(shown))
        for (part in listOf("العنوان: تقرير", "new field:", "الموعد: 27/12/2026, 9:00 AM", "urgent: نعم", "• a.pdf",
            "• b.pdf",
            "• الاسم: سامر", "الأيام: 3", "• أ، ب", "empty: —")) assertTrue(part + "\n" + shown, shown.contains(part))
    }

    @Test fun aDecisionIsSaidInBothLanguages() {
        assertEquals("القرار: أُنجز", ApprovalWords.lines("""{"action":"DONE"}""", true))
        assertEquals("Decision: done\nDue: 1/2/2027", ApprovalWords.lines("""{"action":"DONE","due":"2027-02-01"}""", false))
    }

    @Test fun plainTextAndOddDatesAreLeftAlone() {
        assertNull(ApprovalWords.lines("Meeting tomorrow", true))
        assertNull(ApprovalWords.moment("2026-13-45"))
        assertNull(ApprovalWords.moment("next Monday"))
        assertEquals("لا تفاصيل إضافية.", ApprovalWords.lines("{}", true))
    }

    @Test fun digitsAreAlwaysWestern() {
        val shown = ApprovalWords.lines("""{"at":"2026-12-27T21:05","count":12}""", true)!!
        assertTrue(shown.contains("9:05 PM") && shown.none { it in '\u0660'..'\u0669' })
    }
}
