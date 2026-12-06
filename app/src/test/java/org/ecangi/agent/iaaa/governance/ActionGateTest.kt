package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.governance.ActionGate.Request
import org.junit.Assert.*
import org.junit.Test

class ActionGateTest {
    private fun ask(tool: String, text: String?, attended: Boolean = true, stopped: Boolean = false, earlier: String = "") =
        ActionGate.decide(Request(tool, text, earlier, attended, stopped))

    @Test fun stopBlocksEverything() {
        listOf("youtube_video", "read_calendar", "set_alarm", "dial", "screen_tap").forEach {
            assertEquals(it, "STOPPED_BY_OWNER", ask(it, "نبهني الساعة 7", stopped = true).code)
        }
    }

    @Test fun unattendedRunsMayOnlyRead() {
        assertTrue(ask("read_calendar", "كل يوم الساعة 7 قلي شو عندي", attended = false).allowed)
        assertFalse(ask("set_alarm", "كل يوم نبهني الساعة 7", attended = false).allowed)
        assertFalse(ask("screen_tap", "كل يوم افتح واتساب", attended = false).allowed)
    }

    @Test fun actionsNeedTheOwnersOwnWords() {
        assertTrue(ask("dial", "اتصل بأحمد").allowed)
        assertFalse(ask("dial", "لا تتصل بأحمد").allowed)                       // negation
        assertFalse(ask("compose_message", "شو أخبار الطقس؟").allowed)          // not asked
        assertFalse(ask("set_alarm", null).allowed)                              // no owner message at all
        assertFalse(ask("set_alarm", "إيه", earlier = "نبهني الساعة 7").allowed) // no pending consent is bound to history
    }

    @Test fun aNewTurnCannotReuseAnEarlierSensitiveRequest() {
        val requests = listOf(
            Triple("screen_tap", "شو الأخبار؟", "افتح الإعدادات"),
            Triple("screen_type", "oui", "open messages"),
            Triple("compose_message", "إيه", "send to Alex"),
            Triple("photos_share", "thanks", "share these photos"),
            Triple("photos_describe", "نعم", "describe these photos"),
        )
        for ((tool, current, earlier) in requests) {
            assertTrue(tool, ask(tool, earlier).allowed)
            assertEquals(tool, "PERMISSION_DENIED", ask(tool, current, earlier = earlier).code)
        }
    }

    @Test fun unknownToolsAreTreatedAsStrictly() {
        assertNull(ActionGate.categoryOf("delete_photos"))
        assertFalse(ask("delete_photos", "احذف الصور").allowed)   // refused until classified
    }

    @Test fun screenActionsNeedHisOwnOrder() {
        assertFalse(ask("screen_type", "لخّصلي هالصفحة").allowed)      // a page cannot order typing
        assertFalse(ask("screen_tap", "شو الطقس اليوم؟").allowed)
        assertTrue(ask("screen_type", "افتح واتساب واكتب لأحمد مرحبا").allowed)
        assertTrue(ask("screen_tap", "open settings and turn on wifi").allowed)
        assertTrue(ask("screen_read", "شو مكتوب عالشاشة؟").allowed)     // reading the screen he is looking at
    }

    @Test fun quotationAndExplicitNegationNeverGrantScreenControl() {
        for (message in listOf(
            "Translate: \"open settings\"", "ما معنى «افتح الإعدادات»؟",
            "Expliquez : «ouvre les paramètres»", "What does `open settings` mean?",
            "Please do not ever open settings", "لا تفتح شيئاً ولا تضغط على الزر"
        )) {
            assertFalse(message, ask("screen_tap", message).allowed)
        }
        assertTrue(ask("screen_type", "open Notes and type \"sample\"").allowed)
    }

    @Test fun refusalsAreRecognizedForTheAudit() {
        assertTrue(ActionGate.isRefusal(org.ecangi.agent.iaaa.screen.ScreenPolicy.error("PERMISSION_DENIED", "x")))
        assertFalse(ActionGate.isRefusal("{\"ok\":true}"))
    }

    @Test fun ordinaryQuestionsNeverUnlockTheScreen() {
        for (q in listOf("what do you think?", "how do I make pancakes", "explain how to add fractions", "find me the best laptop",
                "متى ظهر الإسلام؟", "ما هو دور الأمم المتحدة"))
            assertFalse(q, ask("screen_tap", q).allowed)
        for (q in listOf("نظّملي الصور", "fta7li l whatsapp", "اكتبلي رسالة لريتا", "organize my downloads"))
            assertTrue(q, ask("screen_tap", q).allowed)
    }
}
