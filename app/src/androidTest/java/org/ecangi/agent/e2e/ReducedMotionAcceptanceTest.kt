package org.ecangi.agent.e2e

import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.cleanv2.components.pulse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** ACC-09: the phone's own "remove animations" reaches the one thing in Eagle that keeps moving. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ReducedMotionAcceptanceTest {
    private val still = object : MotionDurationScale { override val scaleFactor = 0f }
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(still)

    @Test fun theDotStandsStillWhenAnimationsAreOff() {
        val seen = ArrayList<Float>()
        compose.mainClock.autoAdvance = false
        compose.setContent { pulse(true).let { SideEffect { seen += it } } }
        compose.mainClock.advanceTimeBy(100)
        val settled = seen.size
        compose.mainClock.advanceTimeBy(5_000)
        assertTrue("drawn", settled > 0)
        assertEquals("nothing moves any more: $seen", settled, seen.size)
        assertEquals(1f, seen.last(), 0f)
    }
}
