package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalPhrasesTest {
    @Test fun aCallShowsTheNumberNotJson() {
        assertEquals("الرقم: 70123456", ApprovalPhrases.sentence("dial", """{"number":"70123456"}""", true))
        assertEquals("Number: 70123456", ApprovalPhrases.sentence("dial", """{"number":"70123456"}""", false))
    }

    @Test fun anAlarmAndATimerAreSaidInPlainWords() {
        assertEquals("الساعة 06:00\nالعنوان: اختبار",
            ApprovalPhrases.sentence("set_alarm", """{"time":"06:00","label":"اختبار"}""", true))
        assertEquals("Length: 2 min", ApprovalPhrases.sentence("set_timer", """{"seconds":120}""", false))
        assertEquals("المدة: 1 دقيقة و30 ثانية", ApprovalPhrases.sentence("set_timer", """{"seconds":90}""", true))
    }

    @Test fun aMessageShowsChannelRecipientAndTheWholeText() {
        val text = ApprovalPhrases.sentence("compose_message",
            """{"channel":"sms","to":"أخي","text":"سأتأخر ساعة."}""", true)!!
        assertTrue(text.contains("إلى: أخي"))
        assertTrue(text.endsWith("سأتأخر ساعة."))
    }

    @Test fun anEventShowsTitleAndStartAndOtherToolsAreLeftAlone() {
        val event = ApprovalPhrases.sentence("add_calendar_event",
            """{"title":"اختبار إيجل","start":"2026-12-23T10:00"}""", true)!!
        assertTrue(event.contains("اختبار إيجل") && event.contains("23/12/2026, 10:00 AM") && !event.contains("T10"))
        assertNull(ApprovalPhrases.sentence("web_search", """{"query":"x"}""", true))
        assertNull(ApprovalPhrases.sentence("dial", "not json", true))
    }

    @Test fun noToolFallsBackToTheSaveFileWordingAnymore() {
        listOf("dial", "compose_message", "set_alarm", "set_timer", "add_calendar_event", "screen_tap", "screen_type")
            .forEach { tool ->
                listOf(true, false).forEach { ar ->
                    val title = approvalTitleIn(tool, ar)
                    assertTrue(tool, !title.contains("file", true) && !title.contains("ملف"))
                }
            }
        assertEquals("الموافقة على حفظ ملف؟", approvalTitleIn("save_to_file", true))
        assertEquals("Approve saving a file?", approvalTitleIn("save_to_file", false))
    }

    @Test fun anAccountNeverShowsAsNull() {
        assertEquals("حسابك المرتبط (ca_1)", speaking("ar") { accountName(null, "ca_1") })
        assertEquals("Your linked account (ca_1)", speaking("en") { accountName("null", "ca_1") })
        assertEquals("Your linked account (ca_1)", speaking("en") { accountName("ca_1", "ca_1") })
        assertEquals("me@example.com (ca_1)", accountName("me@example.com", "ca_1"))
    }
}
