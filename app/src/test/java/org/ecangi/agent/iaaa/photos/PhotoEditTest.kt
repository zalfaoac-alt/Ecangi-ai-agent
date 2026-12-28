package org.ecangi.agent.iaaa.photos

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoEditTest {
    @Test fun editsAreCheckedBeforeAnythingIsDrawn() {
        val p = PhotoEdit.parse(JSONObject("""{"rotate":-90,"crop":[10,10,90,90],"max_side":1600,"format":"jpg","quality":5}"""))
        assertEquals(270, p.rotate); assertEquals("jpeg", p.format); assertEquals(10, p.quality);
            assertEquals("jpg", PhotoEdit.extension(p))
        for (bad in listOf("""{"rotate":45}""", """{"crop":[50,0,10,100]}""", """{"format":"gif"}""", """{"max_side":5}"""))
            assertTrue(bad, runCatching { PhotoEdit.parse(JSONObject(bad)) }.isFailure)
    }

    @Test fun resizingKeepsTheShape() {
        assertEquals(1600 to 1200, PhotoEdit.fit(4000, 3000, 1600))
        assertEquals(800 to 600, PhotoEdit.fit(800, 600, 1600))
        assertEquals(4000 to 3000, PhotoEdit.fit(4000, 3000, null))
    }

    @Test fun lightAndContrastChangeNothingWhenTheyAreNotAsked() {            // IMG-14
        val same = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        org.junit.Assert.assertArrayEquals(same, PhotoEdit.light(PhotoEdit.Plan()), 0f)
        assertEquals(63.75f, PhotoEdit.light(PhotoEdit.Plan(brightness = 50))[4], 0.01f)
    }

    @Test fun aCoverHoldsTheWholeBox() =
        assertEquals(listOf(10, 20, 31, 41), PhotoEdit.pixels(listOf(10.4, 20.4, 30.2, 40.2), 100, 100))

    @Test fun malformedCoverCannotBecomeAnUneditedImage() {
        val bad = listOf(
            """{"cover":"[[10,10,90,90]]"}""",
            """{"crop":"[10,10,90,90]"}""",
            """{"crop":["10",10,90,90]}""",
            """{"rotate":90.5}""",
            """{"rotate":"90"}""",
            """{"flip":"true"}"""
        )
        bad.forEach { assertTrue(it, runCatching { PhotoEdit.parse(JSONObject(it)) }.isFailure) }
    }

}
