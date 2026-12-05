package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenActivityLightTest {
    @Test fun aLightIsNeverInteractive() {
        val flags = ScreenActivityLight.WINDOW_FLAGS
        assertTrue(flags and android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
        assertTrue(flags and android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertFalse(flags and android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM != 0)
    }
}
