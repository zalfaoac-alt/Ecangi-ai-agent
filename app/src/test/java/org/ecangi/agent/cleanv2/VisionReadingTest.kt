package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.VisionReading.Shot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionReadingTest {
    private fun shot(name: String, count: Int = 1) = Shot(name, List(count) { byteArrayOf(1, 2, it.toByte()) })
    private fun parts(body: JSONObject) = body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        .let { all -> (0 until all.length()).map { all.getJSONObject(it) } }

    @Test fun onePictureIsAskedAboutWithTheRulesForTablesChartsAndGaps() {    // IMG-01, 02, 04, 05, 10, 11
        val parts = parts(VisionReading.body(listOf(shot("a.jpg")), "شو مكتوب؟"))
        assertEquals(2, parts.size)
        val asked = parts[0].getString("text")
        listOf("this image", "table row by row", "estimate", "[unreadable]", "never fill them", "شو مكتوب؟")
            .forEach { assertTrue(it, it in asked) }
        assertFalse("Compare" in asked)
    }

    @Test fun severalPicturesAreNumberedAndNamedForComparing() {              // IMG-06
        val parts = parts(VisionReading.body(listOf(shot("قبل.jpg"), shot("بعد.jpg")), "ما الفرق؟"))
        assertTrue("Compare the pictures by number" in parts[0].getString("text"))
        assertEquals("Picture 1 (قبل.jpg):", parts[1].getString("text"))
        assertTrue(parts[2].has("inline_data"))
        assertEquals("Picture 2 (بعد.jpg):", parts[3].getString("text"))
    }

    @Test fun aLongScreenshotIsSentInOrderAndCalledOnePicture() {             // IMG-07, IMG-09
        val parts = parts(VisionReading.body(listOf(shot("long.png", 3)), ""))
        assertTrue("in 3 parts" in parts[1].getString("text") && "once" in parts[1].getString("text"))
        assertEquals(3, parts.count { it.has("inline_data") })
        assertFalse("Compare" in parts[0].getString("text"))
    }
}
