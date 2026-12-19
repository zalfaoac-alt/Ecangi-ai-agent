package org.ecangi.agent.voice.live

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LiveBoundRequestTest {
    @Test fun recentButDifferentSpeechIsNotAutomaticAuthorization() = runBlocking {
        val authority = LiveVoiceAuthority()
        authority.input("الصوت مسموع", 1)
        var asked = 0
        assertFalse(authority.authorize("افتح الصور", { 1 }) { asked++; false })
        assertEquals(1, asked)
    }

    @Test fun anotherToolIdDoesNotRenewAnAlreadyUsedUtterance() = runBlocking {
        val authority = LiveVoiceAuthority()
        val question = "افتح الصور"
        authority.input(question, 1)
        assertTrue(authority.authorize(question, { 1 }) { error("exact voice proof should not show another dialog") })
        assertFalse(authority.authorize(question, { 1 }) { error("consumed proof must not prompt again") })
        authority.nextTurn()
        authority.input(question, 2)
        assertTrue(authority.authorize(question, { 2 }) { error("new turn has a new proof") })
    }

    @Test fun approvalFromAnEndedTurnDoesNotAuthorizeTheNext() = runBlocking {
        val authority = LiveVoiceAuthority()
        assertFalse(authority.authorize("افتح الصور", { 1 }) { authority.nextTurn(); true })
    }
}
