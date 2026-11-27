package org.ecangi.agent.iaaa.personal

import org.junit.Assert.assertEquals
import org.junit.Test

class EagleNotificationListenerTest {
    @Test fun codesAndBankAppsAreDroppedOthersKeptNewestFirst() {
        EagleNotificationListener.remember("com.whatsapp", "WhatsApp", "Sami", "see you at 7", 1)
        EagleNotificationListener.remember("com.whish.money", "Whish", "Payment", "received 50$", 2)
        EagleNotificationListener.remember("com.google.android.gm", "Gmail", "Bank", "Your code is 123456", 3)
        EagleNotificationListener.remember("com.facebook.katana", "Facebook", "Rana", "liked your post", 4)
        val r = EagleNotificationListener.recent(10)
        assertEquals(listOf("Facebook", "WhatsApp"), (0 until r.length()).map { r.getJSONObject(it).getString("app") }.take(2))
    }
}
