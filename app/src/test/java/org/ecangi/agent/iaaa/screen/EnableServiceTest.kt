package org.ecangi.agent.iaaa.screen

import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class EnableServiceTest {
    @After fun clear() { ScreenPolicy.resume(byOwner = true) }

    @Test fun aNewQuestionNeverLiftsStop() {
        ScreenPolicy.stopAll()
        assertNull(EnableService.reply("شو الطقس اليوم؟", voice = false))
        assertTrue(ScreenPolicy.stopped.get())
    }

    @Test fun aWrittenOrderLiftsStop() {
        ScreenPolicy.stopAll()
        assertEquals(EnableService.DONE, EnableService.reply("فعّل الخدمة", voice = false))
        assertFalse(ScreenPolicy.stopped.get())
    }

    @Test fun aSpokenOrderNeedsAYes() {
        ScreenPolicy.stopAll()
        assertEquals(EnableService.ASK, EnableService.reply("نسر فعّل الخدمة", voice = true, now = 1000))
        assertTrue(ScreenPolicy.stopped.get())
        assertNull(EnableService.reply("شو الساعة", voice = true, now = 2000))
        assertEquals(EnableService.DONE, EnableService.reply("إيه", voice = true, now = 3000))
        assertFalse(ScreenPolicy.stopped.get())
    }

    @Test fun aLateYesDoesNothing() {
        ScreenPolicy.stopAll()
        EnableService.reply("enable the service", voice = true, now = 0)
        assertNull(EnableService.reply("yes", voice = true, now = EnableService.CONFIRM_MS + 1))
        assertTrue(ScreenPolicy.stopped.get())
    }

    @Test fun questionsAndNegationsAreNotOrders() {
        ScreenPolicy.stopAll()
        listOf("كيف بفعل خدمة الرومينغ عند ألفا؟", "شغل خدمة الموقع", "لا تشغّل الخدمة", "لا تفعّل الخدمة",
            "how do I enable the service on my router", "اسمح لكل الناس", "ارجع اشتغل عالتقرير").forEach {
            assertNull(it, EnableService.reply(it, voice = false))
        }
        assertTrue(ScreenPolicy.stopped.get())
        ScreenPolicy.resume(byOwner = true)
        assertNull(EnableService.reply("كيف بفعّل خدمة الواي فاي؟", voice = false))  // running: questions get answers
    }
}
