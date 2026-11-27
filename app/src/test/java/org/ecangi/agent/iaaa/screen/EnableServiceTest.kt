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
        assertEquals(EnableService.DONE, EnableService.reply("إيه", voice = true, now = 2000))
        assertFalse(ScreenPolicy.stopped.get())
        // Stricter since AUD-006: a yes after another question in between answers that question, not this one.
        ScreenPolicy.stopAll()
        EnableService.reply("نسر فعّل الخدمة", voice = true, now = 3000)
        assertNull(EnableService.reply("شو الساعة", voice = true, now = 4000))
        assertNull(EnableService.reply("إيه", voice = true, now = 5000))
        assertTrue(ScreenPolicy.stopped.get())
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

    @Test fun aYesCountsOnlyForItsOwnQuestionInTheSameConversation() {
        ScreenPolicy.stopAll(byOwner = false)
        assertEquals(EnableService.ASK, EnableService.reply("فعّل الخدمة", voice = true, now = 0, channel = "overlay"))
        assertNull(EnableService.reply("إيه", voice = true, now = 1_000, channel = "chat-talk"))   // another conversation
        assertTrue(ScreenPolicy.stopped.get())
        assertEquals(EnableService.ASK, EnableService.reply("فعّل الخدمة", voice = true, now = 2_000, channel = "overlay"))
        assertNull(EnableService.reply("شو الطقس؟", voice = true, now = 3_000, channel = "overlay"))  // something else said first
        assertNull(EnableService.reply("إيه", voice = true, now = 4_000, channel = "overlay"))
        assertTrue(ScreenPolicy.stopped.get())
        assertEquals(EnableService.ASK, EnableService.reply("فعّل الخدمة", voice = true, now = 5_000, channel = "overlay"))
        ScreenPolicy.stopAll(byOwner = false)                                                       // Stop pressed again
        assertNull(EnableService.reply("إيه", voice = true, now = 6_000, channel = "overlay"))
        assertTrue(ScreenPolicy.stopped.get())
        assertEquals(EnableService.ASK, EnableService.reply("فعّل الخدمة", voice = true, now = 7_000, channel = "overlay"))
        assertEquals(EnableService.DONE, EnableService.reply("إيه", voice = true, now = 8_000, channel = "overlay"))
        assertFalse(ScreenPolicy.stopped.get())
    }
}
