package org.ecangi.agent.cleanv2.components

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test

class PictureZoomTest {
    @Test fun theZoomStaysBetweenTheWholePictureAndFiveTimes() {
        assertEquals(1f, PictureZoom.scale(1f, 0.5f))
        assertEquals(3f, PictureZoom.scale(2f, 1.5f))
        assertEquals(5f, PictureZoom.scale(4f, 3f))
        assertEquals(PictureZoom.CLOSE_UP, PictureZoom.afterDoubleTap(1f))
        assertEquals(1f, PictureZoom.afterDoubleTap(3f))
    }

    @Test fun thePictureCannotBeDraggedOffTheScreen() {
        val still = PictureZoom.shift(Offset(50f, -80f), 1f, 1000, 2000)
        assertEquals(0f, still.x, 0f)
        assertEquals(0f, still.y, 0f)
        assertEquals(Offset(500f, -1000f), PictureZoom.shift(Offset(900f, -5000f), 2f, 1000, 2000))
    }
}
