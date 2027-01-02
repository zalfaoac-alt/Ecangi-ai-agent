package org.ecangi.agent.iaaa.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        assertEquals("https://wa.me/9613123456?text=%D9%85%D8%B1%D8%AD%D8%A8%D8%A7%20Sami",
            PhoneIntents.whatsappUrl("03 123456", "مرحبا Sami"))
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

    @Test fun onlyAnExplicitTimeCorrectionCountsWithTheMessageBefore() {
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("إيه", "نبهني الساعة 7")))
        assertTrue(PhoneIntents.ownerAsked("set_alarm", owner("make it 7:30", "set an alarm for 7")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm",
            owner("اشرح لي بالتفصيل كيف تعمل الساعات الذرية في المختبرات", "نبهني الساعة 7")))
    }

    @Test fun historicalAlarmTextNeverAuthorizesAnUnboundAcknowledgment() {
        val earlier = "ضع منبهاً الساعة ٧:٣٠ صباحاً"
        for (acknowledgment in listOf("نعم", "إيه", "ايه!", "yes", "oui.")) {
            val request = owner(acknowledgment, earlier)
            assertFalse(acknowledgment, PhoneIntents.ownerAsked("set_alarm", request))
            assertFalse(acknowledgment, PhoneIntents.alarmArgumentsAllowed(request, "07:30", null))
        }
        assertTrue(PhoneIntents.alarmArgumentsAllowed(owner(earlier), "07:30", null))
    }

    @Test fun aSingleRequestCanOnlyClaimOneAlarmHandoffEvenConcurrently() {
        val text = "set an alarm for 7:30"
        val request = owner(text)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val claims = (1..16).map { pool.submit<Boolean> { request.claimAlarmDispatch() } }
            assertEquals(1, claims.count { it.get(5, java.util.concurrent.TimeUnit.SECONDS) })
        } finally {
            pool.shutdownNow()
        }
        assertTrue(owner(text).claimAlarmDispatch())
    }

    @Test fun priorTurnDoesNotAuthorizeCurrentPrivateOrExternalActions() {
        val earlierRequests = mapOf(
            "dial" to "اتصل بأحمد",
            "compose_message" to "send to Alex",
            "screen_control" to "open settings",
            "photos_move" to "انقل الصور إلى المجلد",
            "photos_share" to "partage ces photos",
            "remind_at" to "ذكّرني الساعة 7",
            "task_start" to "keep working on it"
        )
        earlierRequests.forEach { (tool, earlier) ->
            assertTrue(tool, PhoneIntents.ownerAsked(tool, owner(earlier)))
            listOf("thanks", "نعم", "oui", "eh", "ما هي النتيجة؟").forEach { current ->
                assertFalse("$tool / $current", PhoneIntents.ownerAsked(tool, owner(current, earlier)))
            }
        }
    }

    @Test fun unrelatedShortTextIsNotAnAlarmFollowUp() {
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("شكرا", "نبهني الساعة 7")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("What time is it?", "set an alarm for 7")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("yes?", "set an alarm for 7")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("make it 25:30", "set an alarm for 7")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("yes", "how does an alarm work?")))
    }

    @Test fun aLebaneseAlarmCorrectionIsBoundToTheExactTimeAndNoAddedLabel() {
        val correction = owner("خلّيها الساعة ٧:٣٠", "نبهني الساعة 7")
        assertTrue(PhoneIntents.ownerAsked("set_alarm", correction))
        assertTrue(PhoneIntents.alarmArgumentsAllowed(correction, "07:30", null))
        assertFalse(PhoneIntents.alarmArgumentsAllowed(correction, "07:31", null))
        assertFalse(PhoneIntents.alarmArgumentsAllowed(correction, "19:30", null))
        assertFalse(PhoneIntents.alarmArgumentsAllowed(correction, "07:30", "Unrequested label"))
        assertFalse(PhoneIntents.alarmArgumentsAllowed(correction, "07:30", 1))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("خليها 7:30", "اتصل بأحمد")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("خليها 7:30", "set a timer and show me the alarm")))
        assertFalse(PhoneIntents.ownerAsked("dial", owner("خليها 7:30", "اتصل بأحمد")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("خليها 27:30", "نبهني الساعة 7")))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("خليها 7:30؟", "نبهني الساعة 7")))
    }

    @Test fun onlyADirectOrderAuthorizesTheRequestedClockArguments() {
        val order = "حط منبه الساعة ٧ الصبح"
        assertTrue(PhoneIntents.alarmArgumentsAllowed(owner(order), "07:00", null))
        assertFalse(PhoneIntents.alarmArgumentsAllowed(owner("نعم", order), "07:00", null))
        listOf(owner(order), owner("نعم", order)).forEach { request ->
            assertFalse(PhoneIntents.alarmArgumentsAllowed(request, "09:00", null))
            assertFalse(PhoneIntents.alarmArgumentsAllowed(request, "07:00", "اجتماع"))
            assertFalse(PhoneIntents.alarmArgumentsAllowed(request, null, null))
        }
    }

    @Test fun formalArabicAndEveningOrdersKeepTheirExactMeaning() {
        val request = owner("ضَع منبّهًا الساعة ۷:۳۰ مساءً")
        assertTrue(PhoneIntents.ordersPhone(request.text))
        assertTrue(PhoneIntents.alarmArgumentsAllowed(request, "19:30", null))
        assertFalse(PhoneIntents.alarmArgumentsAllowed(request, "07:30", null))
        assertTrue(PhoneIntents.alarmArgumentsAllowed(owner("set an alarm for 12 AM"), "00:00", null))
        assertTrue(PhoneIntents.alarmArgumentsAllowed(owner("mets un réveil à 12:45"), "12:45", null))
    }

    @Test fun quotedOwnerAlarmLabelCannotBeAddedDroppedOrReplaced() {
        val order = "set an alarm for 07:30 labeled \"Gym\""
        assertTrue(PhoneIntents.alarmArgumentsAllowed(owner(order), "07:30", "Gym"))
        assertFalse(PhoneIntents.alarmArgumentsAllowed(owner(order), "07:30", "Meeting"))
        assertFalse(PhoneIntents.alarmArgumentsAllowed(owner("yes", order), "07:30", "Meeting"))
        assertFalse(PhoneIntents.alarmArgumentsAllowed(owner(order), "07:30", null))
        assertTrue(PhoneIntents.alarmArgumentsAllowed(owner("make it 8:45", order), "08:45", "Gym"))
    }

    @Test fun alarmMentionsAndUnsupportedExtraConditionsCannotDispatch() {
        listOf("Explain how to set an alarm for 7", "set an alarm for 7 or 8",
            "set an alarm for 7 every Friday", "set an alarm for 7 tomorrow",
            "set an alarm for 7 not 8", "حط منبه الساعة 7 مش بكرا",
            "حط منبه الساعة 7؟", "حط منبه", "set a timer and show me the alarm").forEach { text ->
            assertFalse(text, PhoneIntents.alarmArgumentsAllowed(owner(text), "07:00", null))
            assertFalse(text, PhoneIntents.alarmArgumentsAllowed(owner("yes", text), "07:00", null))
        }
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
        assertFalse(PhoneIntents.ownerAsked("set_alarm", owner("إيه", "نبهني الساعة 7")))
    }

    @Test fun weeklyWordsAndPhoneOrders() {
        assertTrue(PhoneIntents.ownerAsked("schedule_daily", owner("كل اثنين الساعة 8 ابعتلي فرص الشغل")))
        assertTrue(PhoneIntents.ownerAsked("schedule_daily", owner("every Monday at 8 send me job offers")))
        assertTrue(PhoneIntents.ordersPhone("نبهني الساعة 7 الصبح"))
        assertFalse(PhoneIntents.ordersPhone("ذكرني شو قال الرئيس امبارح"))
    }
}
