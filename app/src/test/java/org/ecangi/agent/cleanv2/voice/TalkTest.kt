package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TalkTest {
    private var now = 0L
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val did = mutableListOf<String>()
    private var shown = ""
    private var accepts = true
    private var overVoice = false
    private val out = object : TalkOut {
        override fun phase(phase: TalkPhase) { did += phase.name }
        override fun words(text: String) { shown = text }
        override fun listen(whileReading: Boolean) { did += if (whileReading) "ears over voice" else "ears" }
        override fun closeEars() { did += "closed" }
        override fun send(text: String): Boolean { did += "send $text"; return accepts }
        override fun keep(text: String) { did += "keep $text" }
        override fun stopAnswer() { did += "stop answer" }
        override fun say(text: String) { did += "say $text" }
        override fun hush() { did += "hush" }
        override fun hearsOverVoice() = overVoice
        override fun stillWorking(minutes: Long) = "working $minutes"
    }
    private val talk = Talk(out, VoiceClock({ now }) { wait, work -> timers += (now + wait) to work })

    private fun pass(ms: Long) {
        val until = now + ms
        while (true) {
            val next = timers.filter { it.first <= until }.minByOrNull { it.first } ?: break
            timers.remove(next)
            now = next.first
            next.second()
        }
        now = until
    }
    private fun listening() { talk.start(); pass(Talk.ROOM_MS) }
    private fun thinking(text: String = "ما الطقس") { listening(); talk.sentence(text); pass(Talk.BREATH_MS) }
    private fun speaking(answer: String = "الطقس جميل اليوم في بيروت") { thinking(); talk.answered(answer) }
    private fun said(what: String) = did.count { it == what }

    @Test fun aWholeTurnNeedsNoTouch() {
        speaking()
        assertEquals(1, said("send ما الطقس"))
        assertEquals(1, said("say الطقس جميل اليوم في بيروت"))
        talk.readingOver()
        pass(Talk.ROOM_MS)
        assertEquals(TalkPhase.LISTENING, talk.phase)
        assertEquals("the microphone opens again by itself", 2, said("ears"))
    }

    @Test fun aBreathBetweenTwoSentencesDoesNotCutHimOff() {
        listening()
        talk.sentence("أريد أن أسافر")
        pass(Talk.BREATH_MS - 1)
        talk.hears("إلى")
        pass(Talk.BREATH_MS * 3)
        assertFalse(did.any { it.startsWith("send") })
        talk.sentence("إلى روما")
        pass(Talk.BREATH_MS)
        assertEquals(1, said("send أريد أن أسافر إلى روما"))
    }

    @Test fun aTapStopsTheReadingAtOnceAndListens() {
        speaking()
        did.clear()
        talk.tap()
        assertEquals(TalkPhase.LISTENING, talk.phase)
        assertTrue("hush" in did)
        pass(Talk.ROOM_MS)
        assertEquals(1, said("ears"))
    }

    @Test fun aTapStopsTheWorkAndALateAnswerIsNotRead() {
        thinking()
        talk.tap()
        assertEquals(1, said("stop answer"))
        talk.answered("متأخر")
        assertEquals(0, said("say متأخر"))
        assertEquals(TalkPhase.LISTENING, talk.phase)
    }

    @Test fun hisVoiceInterruptsAndHisSentenceIsSentWithoutTheEcho() {
        overVoice = true
        speaking()
        assertEquals(1, said("ears over voice"))
        talk.saying("الطقس جميل اليوم في بيروت")
        talk.hears("الطقس جميل اليوم")
        assertEquals("its own voice", TalkPhase.SPEAKING, talk.phase)
        talk.hears("الطقس جميل اليوم لا أقصد طرابلس")
        assertEquals(TalkPhase.LISTENING, talk.phase)
        assertEquals("لا أقصد طرابلس", shown)
        talk.sentence("الطقس جميل اليوم لا أقصد طرابلس")
        pass(Talk.BREATH_MS)
        assertEquals(1, said("send لا أقصد طرابلس"))
    }

    @Test fun aWordThatOnlyAsksForSilenceIsNotSentAsAQuestion() {
        overVoice = true
        speaking()
        talk.sentence("وقف")
        pass(Talk.BREATH_MS * 2)
        assertEquals(TalkPhase.LISTENING, talk.phase)
        assertEquals(1, did.count { it.startsWith("send") })
        talk.sentence("لا")
        pass(Talk.BREATH_MS)
        assertEquals("said on its own turn it is an answer", 1, said("send لا"))
    }

    @Test fun aLongWaitIsNotSilent() {
        thinking()
        pass(Talk.FIRST_WORD_MS)
        assertEquals(1, said("say working 0"))
        talk.readingOver()
        assertEquals(TalkPhase.THINKING, talk.phase)
        pass(Talk.EVERY_MS)
        assertEquals(1, said("say working 5"))
        talk.answered("تم")
        pass(Talk.EVERY_MS * 2)
        assertEquals(2, did.count { it.startsWith("say working") })
    }

    @Test fun aForgottenMicrophoneStaysClosedUntilHisTap() {
        listening()
        talk.earsClosed()
        assertEquals(TalkPhase.PAUSED, talk.phase)
        pass(Talk.EVERY_MS)
        assertEquals(1, said("ears"))
        talk.tap(); pass(Talk.ROOM_MS)
        assertEquals(2, said("ears"))
    }

    @Test fun wordsAlreadySaidAreSentWhenTheMicrophoneFails() {
        listening()
        talk.hears("ذكّرني غدا")
        talk.earsClosed()
        assertEquals(1, said("send ذكّرني غدا"))
    }

    @Test fun aMessageTheChatRefusesStaysOnTheScreen() {
        accepts = false
        thinking("سؤال")
        assertEquals(TalkPhase.PAUSED, talk.phase)
        assertEquals("سؤال", shown)
        assertEquals("and goes into the message bar, where he can change it", 1, said("keep سؤال"))
    }

    /** Dot D7-04. */
    @Test fun wordsNotYetSentWhenItEndsAreNotLost() {
        listening(); talk.sentence("أريد أن"); talk.hears("أسافر")
        talk.end()
        assertEquals(1, said("keep أريد أن أسافر"))
        talk.start(); pass(Talk.ROOM_MS); talk.end()
        assertEquals(1, did.count { it.startsWith("keep") })
    }

    @Test fun anApprovalCardHasTheVoiceUntilItIsAnswered() {
        thinking()
        talk.asking(open = true, working = true)
        assertEquals(TalkPhase.ASKING, talk.phase)
        pass(Talk.EVERY_MS)
        assertFalse(did.any { it.startsWith("say working") })
        talk.tap(); talk.hears("نعم"); talk.sentence("نعم")
        assertEquals("the card hears his yes, the chat does not", 1, did.count { it.startsWith("send") })
        talk.asking(open = false, working = true)
        assertEquals(TalkPhase.THINKING, talk.phase)
        talk.answered("أُرسلت")
        assertEquals(1, said("say أُرسلت"))
    }

    @Test fun afterTheEndNothingIsHeardSaidOrSent() {
        listening()
        talk.sentence("كلام")
        talk.end()
        did.clear()
        pass(Talk.EVERY_MS)
        talk.tap(); talk.hears("x"); talk.sentence("x"); talk.earsClosed(); talk.answered("x"); talk.readingOver()
        talk.asking(open = true, working = true); talk.end()
        assertEquals(emptyList<String>(), did)
    }

    @Test fun theEndClosesTheMicrophoneAndTheReading() {
        speaking()
        did.clear()
        talk.end()
        assertTrue("closed" in did && "hush" in did)
        assertFalse(talk.on)
    }

    @Test fun earsThatCannotHearOverTheReadingAreNotOpenedAgainAndAgain() {
        overVoice = true
        speaking()
        repeat(5) { talk.earsClosed() }
        assertEquals(1, said("ears over voice"))
        pass(Talk.WORTH_MS)
        talk.earsClosed()
        assertEquals("a long answer", 2, said("ears over voice"))
    }

    @Test fun anEmptyAnswerGivesHimTheTurnBack() {
        thinking()
        talk.answered(" ")
        assertEquals(TalkPhase.LISTENING, talk.phase)
    }

    @Test fun aMessageHeTypedMeanwhileIsAnsweredAloudToo() {
        listening()
        talk.earsClosed()
        talk.working()
        assertEquals(TalkPhase.THINKING, talk.phase)
        talk.answered("جواب")
        assertEquals(1, said("say جواب"))
    }
}
