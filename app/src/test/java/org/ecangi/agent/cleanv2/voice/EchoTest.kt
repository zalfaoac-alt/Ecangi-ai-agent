package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoTest {
    private val reading = "السعر ارتفع اليوم إلى ثلاثة دولارات، والسبب هو الطلب الكبير."

    @Test fun eaglesOwnVoiceIsNeverTakenForHis() {
        assertEquals("", Echo.own("السعر ارتفع اليوم الى ثلاثه دولارات", reading))
        assertFalse(Echo.interrupts("السعر ارتفع اليوم الى ثلاثه دولارات والسبب", reading))
    }

    @Test fun anEchoWrittenALittleWrongIsStillTheEcho() {
        assertFalse(Echo.interrupts("السعر ارتفاع اليوم الى ثلاث دولار", reading))
        assertFalse("one strange word is a noise", Echo.interrupts("السعر ارتفع طاولة", reading))
    }

    @Test fun hisWordsAfterTheEchoAreHeardWithoutIt() {
        val heard = "السعر ارتفع اليوم لحظة أعطني سعر الذهب"
        assertTrue(Echo.interrupts(heard, reading))
        assertEquals("لحظة أعطني سعر الذهب", Echo.own(heard, reading))
    }

    @Test fun oneWordThatAsksForSilenceIsEnoughUnlessEagleSaidIt() {
        assertTrue(Echo.interrupts("السعر ارتفع وقف", reading))
        assertTrue(Echo.interrupts("stop", "The price went up today"))
        assertFalse(Echo.interrupts("stop", "The bus will stop at ten"))
    }

    @Test fun withoutAReadingEverythingIsHis() {
        assertEquals("ما أخبار اليوم", Echo.own("ما أخبار اليوم", ""))
        assertEquals("", Echo.own("  ", ""))
    }
}
