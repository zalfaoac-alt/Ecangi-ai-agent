package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class CameraCaptureTest {
    @Test fun theNameCarriesTheMomentOfTheCapture() =
        assertEquals("photo-20261223-013045.jpg",
            CameraCapture.fileName(Instant.parse("2026-12-23T01:30:45Z"), ZoneOffset.UTC))

    @Test fun aTakenNameGetsTheNextFreeNumber() {
        assertEquals("a.jpg", CameraCapture.uniqueName("a.jpg") { false })
        assertEquals("a-2.jpg", CameraCapture.uniqueName("a.jpg") { it == "a.jpg" })
        assertEquals("a-3.jpg", CameraCapture.uniqueName("a.jpg") { it == "a.jpg" || it == "a-2.jpg" })
    }

    @Test fun onlyANonEmptyCaptureWithinTheSizeLimitIsUsable() {
        assertFalse(CameraCapture.usable(0))
        assertTrue(CameraCapture.usable(1))
        assertTrue(CameraCapture.usable(CameraCapture.MAX_BYTES))
        assertFalse(CameraCapture.usable(CameraCapture.MAX_BYTES + 1))
    }

    @Test fun theFailureTextFollowsTheLanguage() {
        assertEquals("تعذّر التقاط الصورة. حاول مرة أخرى.", CameraCapture.failureText("ar"))
        assertEquals("Impossible de prendre la photo. Réessayez.", CameraCapture.failureText("fr"))
        assertEquals("The photo could not be taken. Please try again.", CameraCapture.failureText("en"))
    }
}
