package org.ecangi.agent.iaaa.phone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** EAG-023: the pending alarm offer, pure logic (the Android test checks the real clock intents). */
class PendingAlarmTest {
    private val vague = "نبهني بكرا الصبح"

    @Before fun clear() = PendingAlarm.clear()

    // shared JVM: no offer may leak into another test class
    @org.junit.After fun leaveNoOffer() = PendingAlarm.clear()

    @Test fun onlyABarePlainYesCounts() {
        listOf("نعم", "أيوه", "تمام", "yes", "OK", "oui", "إيجل، نعم", "yes!").forEach {
            assertTrue(it, PendingAlarm.isBareYes(it)) }
        listOf("نعم الساعة 8", "yes but at 8", "لا", "نعم؟ لا خليه بكرا", "ok set two alarms").forEach {
            assertFalse(it, PendingAlarm.isBareYes(it)) }
    }

    @Test fun anOfferIsConsumedOnceForItsExactArgumentsOnly() {
        PendingAlarm.offer(7 to 0, "الدوا", vague, now = 1_000)
        val yes = PhoneIntents.Owner("نعم", vague)
        assertFalse(PendingAlarm.consume(yes, 8 to 0, "الدوا", now = 2_000))
        assertFalse(PendingAlarm.consume(yes, 7 to 0, null, now = 2_000))
        assertTrue(PendingAlarm.consume(yes, 7 to 0, " الدوا ", now = 2_000))
        assertFalse("spent", PendingAlarm.consume(yes, 7 to 0, "الدوا", now = 2_001))
    }

    @Test fun theYesMustAnswerTheMessageThatProducedTheOfferAndInTime() {
        PendingAlarm.offer(7 to 0, null, vague, now = 0)
        assertFalse(PendingAlarm.answers(PhoneIntents.Owner("نعم", "شو الطقس"), now = 1))
        assertFalse(PendingAlarm.answers(PhoneIntents.Owner("نعم", vague), now = PendingAlarm.TTL_MS + 1))
        assertTrue(PendingAlarm.answers(PhoneIntents.Owner("نعم", vague), now = PendingAlarm.TTL_MS))
        assertFalse("a date moved back proves nothing",
            PendingAlarm.answers(PhoneIntents.Owner("نعم", vague), now = -1))
    }

    // Owner protocol (Dec 10 2026): the gate no longer reads his words, so an offer is not needed to pass it; it still
    // refuses an unattended run. The offer helpers below stay as pure functions.
    @Test fun theActionGateInFrontOfTheToolNeedsOnlyHisPresenceAndMessage() {
        fun gate(text: String, earlier: String, attended: Boolean = true) =
            org.ecangi.agent.iaaa.governance.ActionGate.decide(
            org.ecangi.agent.iaaa.governance.ActionGate.Request("set_alarm", text, earlier, attended,
            stopped = false)).allowed
        assertTrue(gate("نعم", vague))
        assertTrue(gate("حضّرلي منبه 6:30", ""))
        assertFalse("never in an unattended run", gate("نعم", vague, attended = false))
    }

    @Test fun theGatesUseTheOfferAndNothingElse() {
        val yes = PhoneIntents.Owner("نعم", vague)
        assertFalse("no offer: a bare yes asks for nothing", PhoneIntents.ownerAsked("set_alarm", yes))
        PendingAlarm.offer(7 to 0, null, vague)
        assertTrue(PhoneIntents.ownerAsked("set_alarm", yes))
        assertTrue(PhoneIntents.alarmOnlyByOffer(yes))
        assertTrue(PhoneIntents.alarmArgumentsAllowed(yes, "07:00", null))
        assertFalse(PhoneIntents.alarmArgumentsAllowed(yes, "07:30", null))
        assertFalse("other tools never ride on an alarm offer", PhoneIntents.ownerAsked("compose_message", yes))
        assertTrue(PhoneIntents.alarmNeedsOffer(PhoneIntents.Owner(vague)))
        assertFalse(PhoneIntents.alarmNeedsOffer(PhoneIntents.Owner("نبهني الساعة 7")))
    }
}
