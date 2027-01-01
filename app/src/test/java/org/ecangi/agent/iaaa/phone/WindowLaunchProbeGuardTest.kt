package org.ecangi.agent.iaaa.phone

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowLaunchProbeGuardTest {
    @Test fun onlyAFreshMatchingWindowConfirmsTheLaunch() = runBlocking {
        val probe = WindowLaunchProbe()
        val t = probe.begin("com.whatsapp", since = 1_000)!!
        assertTrue(probe.expects("com.whatsapp")); assertFalse(probe.expects("com.android.chrome"))
        probe.observe("com.android.chrome", eventAt = 1_100, now = 1_200)   // another app
        probe.observe("com.whatsapp", eventAt = 900, now = 1_200)            // stale event from before the launch
        probe.observe("com.whatsapp", eventAt = 1_100, now = 1_000 + WindowLaunchProbe.WAIT_MS + 1)  // too late
        assertFalse(t.observed.isCompleted)
        probe.observe("com.whatsapp", eventAt = 1_100, now = 1_200)
        assertTrue(t.observed.await())
    }

    @Test fun endingWithoutAWindowReportsNotSeenAndFreesTheProbe() = runBlocking {
        val probe = WindowLaunchProbe()
        val t = probe.begin("com.whatsapp", 0)!!
        assertNull(probe.begin("com.google.android.dialer", 0))   // one launch at a time
        probe.end(t)
        assertEquals(false, t.observed.await())
        assertFalse(probe.expects("com.whatsapp"))
        val next = probe.begin("com.google.android.dialer", 10)!!
        probe.clear()
        assertEquals(false, next.observed.await())
    }
}
