package org.ecangi.agent.iaaa.screen

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnableServiceTest {
    @After fun clear() { ScreenPolicy.resume(byOwner = true) }

    @Test fun aNewQuestionNeverLiftsStop() {
        ScreenPolicy.stopAll()
        assertNull(EnableService.reply("شو الطقس اليوم؟"))
        assertTrue(ScreenPolicy.stopped.get())
    }

    @Test fun aWrittenOrderLiftsStop() {
        ScreenPolicy.stopAll()
        assertEquals(EnableService.DONE, EnableService.reply("فعّل الخدمة"))
        assertFalse(ScreenPolicy.stopped.get())
    }

    @Test fun questionsAndNegationsAreNotOrders() {
        ScreenPolicy.stopAll()
        listOf("كيف بفعل خدمة الرومينغ عند ألفا؟", "شغل خدمة الموقع", "لا تشغّل الخدمة", "لا تفعّل الخدمة",
            "how do I enable the service on my router", "اسمح لكل الناس", "ارجع اشتغل عالتقرير").forEach {
            assertNull(it, EnableService.reply(it))
        }
        assertTrue(ScreenPolicy.stopped.get())
        ScreenPolicy.resume(byOwner = true)
        assertNull(EnableService.reply("كيف بفعّل خدمة الواي فاي؟"))  // running: questions get answers
    }
}
