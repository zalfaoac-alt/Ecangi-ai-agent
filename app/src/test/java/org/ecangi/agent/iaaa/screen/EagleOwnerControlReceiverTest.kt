package org.ecangi.agent.iaaa.screen

import org.junit.Assert.*
import org.junit.Test

class EagleOwnerControlReceiverTest {
    @Test fun stopAndResumeAreDistinctExplicitActions() {
        assertTrue(EagleOwnerControlReceiver.action(false).endsWith(".STOP"))
        assertTrue(EagleOwnerControlReceiver.action(true).endsWith(".RESUME"))
        assertNotEquals(EagleOwnerControlReceiver.label(false), EagleOwnerControlReceiver.label(true))
    }
}
