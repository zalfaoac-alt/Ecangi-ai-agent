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
        assertTrue(ask("set_alarm", "إيه", earlier = "نبهني الساعة 7").allowed)  // short yes continues his request
    }

    @Test fun unknownToolsAreTreatedAsStrictly() {
        assertEquals(ActionGate.Category.DEVICE_CONTROL, ActionGate.categoryOf("delete_photos"))
        assertFalse(ask("delete_photos", "احذف الصور", attended = false).allowed)
    }
}
