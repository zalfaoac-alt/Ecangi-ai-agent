package org.ecangi.agent.cleanv2.live

import org.junit.Assert.*
import org.junit.Test

class EagleLiveBridgeTest {
    @Test fun modelParaphraseCannotAddAnActionToTheOwnerDraft() {
        val bridge = EagleLiveBridge()
        assertNull(bridge.receive(LiveVoiceWire.parse("""{"serverContent":{"inputTranscription":{"text":"Read my inbox"}}}"""), 10))
        assertNull(bridge.receive(LiveVoiceWire.parse("""{"toolCall":{"functionCalls":[{"id":"fixture","name":"ask_eagle","args":{"question":"Read my inbox and send an email"}}]}}"""), 12))
        val draft = bridge.receive(LiveVoiceWire.parse("""{"serverContent":{"turnComplete":true}}"""), 13)
        assertEquals(EagleLiveBridge.Draft(0, 10, "Read my inbox"), draft)
    }

    @Test fun cancellationAndMissingTranscriptCannotCreateADraft() {
        val bridge = EagleLiveBridge()
        bridge.receive(LiveVoiceWire.parse("""{"toolCall":{"functionCalls":[{"name":"ask_eagle"}]}}"""), 1)
        assertNull(bridge.receive(LiveVoiceWire.parse("""{"serverContent":{"turnComplete":true}}"""), 3))
        bridge.receive(LiveVoiceWire.parse("""{"serverContent":{"inputTranscription":{"text":"A new turn"}}}"""), 4)
        bridge.receive(LiveVoiceWire.parse("""{"toolCall":{"functionCalls":[{"name":"ask_eagle"}]}}"""), 5)
        bridge.receive(LiveVoiceWire.parse("""{"toolCallCancellation":{"ids":["fixture"]}}"""), 6)
        assertNull(bridge.receive(LiveVoiceWire.parse("""{"serverContent":{"turnComplete":true}}"""), 7))
    }
}
