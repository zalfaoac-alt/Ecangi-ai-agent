package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class VoiceRecognitionTest {
    @Test fun callbackContractDistinguishesPartialsFinalsAndFailures() {
        val finals = mutableListOf<String>()
        val partials = mutableListOf<String>()
        val failures = mutableListOf<Int>()
        val callbacks = VoiceRecognition.Callbacks(
            { finals.add(it) }, { partials.add(it) }, {}, { failures.add(it) }, {}
        )
        callbacks.partial("اسمي")
        callbacks.final("اسمي جاد، مش زياد")
        callbacks.failure(9)
        assertEquals(listOf("اسمي"), partials)
        assertEquals(listOf("اسمي جاد، مش زياد"), finals)
        assertEquals(listOf(9), failures)
    }
}
