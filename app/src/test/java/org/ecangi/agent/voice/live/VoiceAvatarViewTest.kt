package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test

class VoiceAvatarViewTest {
    @Test fun statusIsDiscoverableWithoutSeeingTheBadgeOrAnimation() {
        val label = accessibleAvatarLabel(VoiceAvatar.MISHKA, AvatarMoment.APPROVAL)
        assertTrue(label.contains("ميشكا"))
        assertTrue(label.contains("بانتظار"))
        assertTrue(label.contains("الموافقة"))
        assertFalse(AvatarMoment.IDLE.animate)
        assertFalse(AvatarMoment.DISCONNECTED.animate)
    }
}
