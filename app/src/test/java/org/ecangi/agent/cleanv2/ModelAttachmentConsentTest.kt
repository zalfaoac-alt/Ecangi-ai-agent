package org.ecangi.agent.cleanv2

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.junit.Assert.*
import org.junit.Test

class ModelAttachmentConsentTest {
    private val question = "Summarize the fixture."
    private val prepared = "User question: $question\nTranscript: synthetic fixture"

    @Test fun preparedAttachmentDoesNotPassWithoutSeparateConsentForItsExactText() = runBlocking {
        val gate = SessionToolApproval()
        val task = async(start = CoroutineStart.UNDISPATCHED) {
            ModelAttachmentConsent.requireIfPrepared(gate, question, prepared)
            "ready"
        }
        val card = requireNotNull(gate.pending.value)
        assertEquals(ModelAttachmentConsent.TOOL, card.tool)
        assertEquals(ModelAttachmentConsent.DESTINATION, card.target)
        assertEquals(prepared, card.preview)
        assertFalse(task.isCompleted)
        gate.decide(card.id, true)
        assertEquals("ready", task.await())
        assertNull(gate.pending.value)
    }

    @Test fun deniedAndOverlongAttachmentTextNeverBecomesAnApprovedPayload() = runBlocking {
        val refused = runCatching { ModelAttachmentConsent.requireIfPrepared(DenyAllAuthorizations(), question, prepared) }
            .exceptionOrNull()
        assertTrue(refused is ModelAttachmentConsent.Refused)
        val gate = SessionToolApproval()
        val long = runCatching { ModelAttachmentConsent.requireIfPrepared(
            gate, question, prepared + "x".repeat(SessionToolApproval.PREVIEW_LIMIT)) }.exceptionOrNull()
        assertTrue((long as ModelAttachmentConsent.Refused).oversized)
        assertNull(gate.pending.value)
        ModelAttachmentConsent.requireIfPrepared(DenyAllAuthorizations(), question, question)
    }
}
