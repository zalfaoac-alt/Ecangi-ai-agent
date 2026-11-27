package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class CallPathTest {
    @Test fun theCallPathIsUsedOnlyWhenItHelpsAndNeverDuringACall() {
        assertTrue(CallPath.useful(cutInWanted = true, echoCanceller = true, inCall = false, loudspeakerOnly = true))
        assertFalse(CallPath.useful(true, true, inCall = true, loudspeakerOnly = true))          // a real call: never touched
        assertFalse(CallPath.useful(true, true, false, loudspeakerOnly = false))                 // headphones / car: no echo
        assertFalse(CallPath.useful(true, echoCanceller = false, inCall = false, loudspeakerOnly = true))
        assertFalse(CallPath.useful(cutInWanted = false, echoCanceller = true, inCall = false, loudspeakerOnly = true))
    }
}
