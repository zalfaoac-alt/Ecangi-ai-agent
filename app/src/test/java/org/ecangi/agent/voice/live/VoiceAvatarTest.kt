package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test

class VoiceAvatarTest {
    @Test fun namedPresetsFollowAutomaticChoiceAndUnknownIsNeutral() {
        assertEquals(VoiceAvatar.MISHKA, AvatarChoice.AUTO.avatar("Sulafat"))
        assertEquals(VoiceAvatar.MISHKA, AvatarChoice.AUTO.avatar("Vindemiatrix"))
        assertEquals(VoiceAvatar.LEO, AvatarChoice.AUTO.avatar("Charon"))
        assertEquals(VoiceAvatar.EAGLE, AvatarChoice.AUTO.avatar(null))
        assertEquals(VoiceAvatar.EAGLE, AvatarChoice.AUTO.avatar("unknown"))
        assertEquals(VoiceAvatar.LEO, AvatarChoice.LEO.avatar("Sulafat"))
        assertEquals(VoiceAvatar.MISHKA, AvatarChoice.MISHKA.avatar("Charon"))
    }

    @Test fun badgeMirrorsKnownPhaseAndDoesNotClaimIdleListeningOrSuccess() {
        fun state(phase: LiveReadiness.Phase?, approval: Boolean = false, lost: Boolean = false,
                  latest: String? = null, ready: Boolean = false, busy: Boolean = false, active: Boolean = true) =
            AvatarMoment.from(active, lost, phase, approval, latest, ready, busy)
        assertEquals(AvatarMoment.IDLE, state(LiveReadiness.Phase.LISTENING, active = false))
        assertEquals(AvatarMoment.CONNECTING, state(null))
        assertEquals(AvatarMoment.LISTENING, state(LiveReadiness.Phase.LISTENING))
        assertEquals(AvatarMoment.LISTENING_AND_WORKING, state(LiveReadiness.Phase.LISTENING, busy = true))
        assertEquals(AvatarMoment.WAITING_RESPONSE, state(LiveReadiness.Phase.WAITING_RESPONSE))
        assertEquals(AvatarMoment.APPROVAL, state(LiveReadiness.Phase.LISTENING, approval = true))
        assertEquals(AvatarMoment.SPEAKING, state(LiveReadiness.Phase.SPEAKING, ready = true))
        assertEquals(AvatarMoment.RESULT, state(LiveReadiness.Phase.LISTENING, ready = true))
        assertEquals(AvatarMoment.ENDED, state(LiveReadiness.Phase.LISTENING, latest = "TIMED_OUT"))
        assertEquals(AvatarMoment.MIC_UNAVAILABLE, state(LiveReadiness.Phase.MIC_UNAVAILABLE))
        assertEquals(AvatarMoment.DISCONNECTED, state(LiveReadiness.Phase.LISTENING, lost = true))
        assertEquals(AvatarMoment.DISCONNECTED, state(null, lost = true, active = false))
    }
}
