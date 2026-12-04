package org.ecangi.agent.iaaa.phone

import org.junit.Assert.*
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class PhoneIntentsTest {
    @Test fun timesOfDay() {
        assertEquals(7 to 30, PhoneIntents.timeOfDay("7:30"))
        assertEquals(19 to 5, PhoneIntents.timeOfDay("19.05"))
        assertNull(PhoneIntents.timeOfDay("25:00"))
        assertNull(PhoneIntents.timeOfDay("tomorrow"))
    }

    @Test fun localDateTimes() {
        assertEquals(0L, PhoneIntents.epochMillis("1970-01-01T00:00", ZoneId.of("UTC")))
        assertNull(PhoneIntents.epochMillis("3 December"))
    }

    @Test fun lebaneseNumbersBecomeInternational() {
        assertEquals("9613123456", PhoneIntents.internationalDigits("03 123 456"))
        assertEquals("9613123456", PhoneIntents.internationalDigits("+961 3 123 456"))
        assertEquals("9613123456", PhoneIntents.internationalDigits("00961-3-123456"))
        assertNull(PhoneIntents.internationalDigits("12"))
    }

    @Test fun whatsappLinksCarryTheText() {
        assertEquals("https://wa.me/9613123456?text=%D9%85%D8%B1%D8%AD%D8%A8%D8%A7%20Sami", PhoneIntents.whatsappUrl("03 123456", "مرحبا Sami"))
        assertTrue(PhoneIntents.whatsappUrl(null, "hi").startsWith("https://wa.me/?text="))
    }

    private fun owner(t: String, earlier: String = "") = PhoneIntents.Owner(t, earlier)

    @Test fun phoneActionsNeedTheOwnersOwnWords() {
        assertTrue(PhoneIntents.ownerAsked("set_alarm", owner("نبهني الساعة 7")))
        assertTrue(PhoneIntents.ownerAsked("compose_message", owner("ابعت رسالة واتساب لسامي")))
        assertTrue(PhoneIntents.ownerAsked("dial", owner("اتصل بأمي")))
        assertTrue(PhoneIntents.ownerAsked("dial", owner("تلفنلي لماما")))
        assertTrue(PhoneIntents.ownerAsked("navigate", owner("وديني ع جبيل")))
        assertFalse(PhoneIntents.ownerAsked("dial", owner("ما هي عاصمة فرنسا؟")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("ترجم هذا النص")))
        assertFalse(PhoneIntents.ownerAsked("dial", null))
    }

    @Test fun ordinaryWordsDoNotOpenPhoneActions() {
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("this is alarming news")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("réveillon à Beyrouth")))
        assertFalse(PhoneIntents.ownerAsked("compose_message", owner("translate this text")))
        assertFalse(PhoneIntents.ownerAsked("compose_message", owner("لخّص هذه الرسالة")))
        assertFalse(PhoneIntents.ownerAsked("navigate", owner("تعلمت عن طريق الإنترنت")))
        assertFalse(PhoneIntents.ownerAsked("add_calendar_event", owner("متى موعد الانتخابات؟")))
        assertFalse(PhoneIntents.ownerAsked("dial", owner("which phone should I buy?")))
    }

    @Test fun aReversibleFollowUpMustNameTheActionInTheCurrentMessage() {
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("إيه", "نبهني الساعة 7")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("make it 7:30", "set an alarm for 7")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("اشرح لي بالتفصيل كيف تعمل الساعات الذرية في المختبرات", "نبهني الساعة 7")))
        assertTrue(PhoneIntents.ownerAsked("set_alarm", owner("change the alarm to 7:30", "set an alarm for 7")))
    }

    @Test fun nearbyPlacesNeedTheOwnersWords() {
        assertTrue(PhoneIntents.ownerAsked("find_nearby", owner("وين أقرب صيدلية؟")))
        assertTrue(PhoneIntents.ownerAsked("find_nearby", owner("restaurants near me")))
        assertTrue(PhoneIntents.ownerAsked("find_nearby", owner("une pharmacie à proximité")))
        assertFalse(PhoneIntents.ownerAsked("find_nearby", owner("ما هي أفضل مطاعم بيروت؟")))
        assertFalse(PhoneIntents.ownerAsked("find_nearby", owner("سأرسل لك التقرير قريباً")))
        assertFalse(PhoneIntents.ownerAsked("find_nearby", owner("حديث عن الاقتصاد")))
        assertFalse(PhoneIntents.ownerAsked("find_nearby", owner("سأرسله قريبًا")))
    }

    @Test fun everydayWordsAreNotActions() {
        listOf("ما سعر الغاز اليوم؟", "طقس الغد في بيروت", "آخر أخبار وقف إطلاق النار", "احكيلي عن تاريخ صور",
            "how to stop smoking").forEach { assertFalse(it, PhoneIntents.anyAction(it)) }
        assertTrue(PhoneIntents.ownerAsked("cancel_schedule", owner("وقف التذكير اليومي")))
        assertTrue(PhoneIntents.ownerAsked("dial", owner("احكي مع أحمد")))
    }

    @Test fun aNegatedRequestIsNotARequest() {
        assertFalse(PhoneIntents.ownerAsked("dial", owner("لا تتصل بأحمد")))
        assertFalse(PhoneIntents.ownerAsked("dial", owner("don't call Ahmad")))
        assertFalse(PhoneIntents.ownerAsked("dial", owner("ne l'appelle pas")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("لا، خلص", "نبهني الساعة 7")))
        assertTrue(PhoneIntents.ownerAsked("dial", owner("اتصل بأحمد")))
        assertTrue(PhoneIntents.ownerAsked("set_alarm", owner("إيه، اضبط المنبّه الساعة 7")))
    }

    @Test fun weeklyWordsAndPhoneOrders() {
        assertTrue(PhoneIntents.ownerAsked("schedule_daily", owner("كل اثنين الساعة 8 ابعتلي فرص الشغل")))
        assertTrue(PhoneIntents.ownerAsked("schedule_daily", owner("every Monday at 8 send me job offers")))
        assertTrue(PhoneIntents.ordersPhone("نبهني الساعة 7 الصبح"))
        assertFalse(PhoneIntents.ordersPhone("ذكرني شو قال الرئيس امبارح"))
    }

    /** Audit Fahm-90 G15: a message that both asks to send and refuses it sends nothing. */
    @Test fun sendAndDoNotSendInOneMessageAuthorisesNothing() {
        listOf("ابعت لسامي الرسالة، لا ترسلها", "Send it to Sam. Don't send it yet.", "Envoie-le à Sam, ne l'envoie pas.",
            "eb3at la Sami el msg bas ma teb3at hala2", "Envoie le devis à Léa. N'envoie pas le devis à Léa.").forEach { text ->
            assertFalse(text, PhoneIntents.ownerAsked("compose_message", PhoneIntents.Owner(text)))
            assertTrue(text, PhoneIntents.refusesOutward(text))
        }
        assertTrue(PhoneIntents.ownerAsked("compose_message", PhoneIntents.Owner("ابعت لسامي رسالة انو وصلت")))
        assertFalse(PhoneIntents.refusesOutward("لا تنسى تذكرني بكرا"))
    }
}
