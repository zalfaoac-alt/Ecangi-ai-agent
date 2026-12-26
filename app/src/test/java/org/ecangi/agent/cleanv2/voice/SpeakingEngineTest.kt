package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakingEngineTest {
    private val events = object : SpeechEvents {
        override fun started(utterance: String) = Unit
        override fun range(utterance: String, start: Int, end: Int) = Unit
        override fun ended(utterance: String, spoken: Boolean) = Unit
    }

    @Test fun anEngineThatIsNotOpenRefusesTextInsteadOfLosingItSilently() {
        val engine = SpeakingEngine(events)
        assertFalse(engine.say("text", "id#0#0", flush = true))
        val failed = mutableListOf<Boolean>()
        Reading("id", "m", listOf("text"), engine, {}) { failed += true }.start()
        assertTrue(failed.single())
    }

    @Test fun stoppingOrClosingBeforeTheFirstUseIsHarmless() {
        SpeakingEngine(events).run { silence(); rate(1f); close(); silence() }
    }
}
