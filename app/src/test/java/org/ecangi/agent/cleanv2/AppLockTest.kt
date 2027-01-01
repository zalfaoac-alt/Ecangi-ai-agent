package org.ecangi.agent.cleanv2

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {
    @Test fun locksOnlyWhenOnSecureAndAwayLongEnough() {
        assertTrue(AppLock.shouldLock(on = true, phoneSecure = true, awaySince = null, now = 0))
        assertTrue(AppLock.shouldLock(true, true, 0, AppLock.GRACE_MS))
        assertFalse(AppLock.shouldLock(true, true, 0, AppLock.GRACE_MS - 1))
        assertFalse(AppLock.shouldLock(true, true, AppLock.GRACE_MS + 5, 5))   // just unlocked
        assertTrue("the date was moved back while he was away", AppLock.shouldLock(true, true, 5_000_000, 0))
        assertFalse(AppLock.shouldLock(false, true, null, 0))
        assertFalse(AppLock.shouldLock(true, false, null, 0))
        assertTrue(AppLock.shouldLock(true, true, AppLock.PROMPTING, 0))  // a cancelled prompt never lets anyone in
    }
}
