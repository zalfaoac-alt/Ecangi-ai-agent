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

    /** ACC-08: every step a finger can do has a named action, and it stays inside the picture. */
    @Test fun theScreenReaderCanZoomAndMove() = org.ecangi.agent.cleanv2.speaking("en") {
        var scale = 1f; var shift = Offset.Zero
        fun names() = PictureZoom.actions(scale, shift) { _, _, _, _ -> }.map { it.first }
        fun act(name: String) = PictureZoom.actions(scale, shift) { s, o, w, h -> scale = s;
            shift = PictureZoom.shift(o, s, w, h) }
            .first { it.first == name }.second(100, 200)
        assertEquals(listOf("Zoom in"), names())
        act("Zoom in")
        assertEquals(1.6f, scale)
        assertEquals(listOf("Zoom in", "Zoom out", "Move right", "Move left", "Move up", "Move down"), names())
        act("Move right")
        assertEquals(-30f, shift.x, 0.01f)
        repeat(9) { if ("Zoom in" in names()) act("Zoom in") }
        assertEquals(5f, scale)
        repeat(9) { if ("Zoom out" in names()) act("Zoom out") }
        assertEquals(1f to Offset.Zero, scale to shift)
    }
}
