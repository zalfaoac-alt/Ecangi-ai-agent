package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionPictureTest {
    @Test fun aPhotoOrAPhoneScreenStaysOnePicture() {
        listOf(4032 to 3024, 3024 to 4032, 1080 to 2400, 1 to 1).forEach { (w, h) ->
            assertEquals(listOf(VisionPicture.Piece(0, 0, w, h)), VisionPicture.pieces(w, h))
        }
    }

    @Test fun aLongScreenshotIsCutWithNothingLostBetweenThePieces() {        // IMG-07, IMG-09
        listOf(1080 to 12_000, 12_000 to 1080, 720 to 40_000, 1080 to 2_900).forEach { (w, h) ->
            val pieces = VisionPicture.pieces(w, h)
            val tall = h > w
            fun from(p: VisionPicture.Piece) = if (tall) p.y else p.x
            fun to(p: VisionPicture.Piece) = if (tall) p.y + p.height else p.x + p.width
            assertTrue("$w x $h gives ${pieces.size}", pieces.size in 2..8)
            assertEquals(0, from(pieces.first()))
            assertEquals(maxOf(w, h), to(pieces.last()))
            pieces.zipWithNext { a, b -> assertTrue("a line on the cut is in both pieces", from(b) < to(a)) }
            pieces.forEach { assertEquals(minOf(w, h), if (tall) it.width else it.height) }
        }
    }

    @Test fun theWordsOfALongScreenshotStayReadable() {
        val piece = VisionPicture.pieces(1080, 12_000).first()
        assertTrue(VisionPicture.fitted(piece.width, piece.height).first > 900)
        assertEquals(2048 to 1536, VisionPicture.fitted(4032, 3024))
        assertEquals("a small picture is not blown up", 320 to 240, VisionPicture.fitted(320, 240))
    }

    /** PRV-12: on paper the shared strip would print the same line twice. */
    @Test fun forThePrinterThePiecesMeetWithoutRepeatingALine() =
        listOf(1080 to 12_000, 12_000 to 1080).forEach { (w, h) ->
        val pieces = VisionPicture.pieces(w, h, repeated = false)
        assertEquals(VisionPicture.pieces(w, h).size, pieces.size)
        assertEquals(maxOf(w, h), pieces.sumOf { if (h > w) it.height else it.width })
    }

    @Test fun extremeMetadataCannotOverflowStripGeometry() {
        val strips = VisionPicture.pieces(700_000_000, Int.MAX_VALUE)
        org.junit.Assert.assertTrue(strips.size <= 8)
        org.junit.Assert.assertTrue(strips.all { it.height > 0 && it.width > 0 })
        org.junit.Assert.assertEquals(Int.MAX_VALUE.toLong(), strips.last().y.toLong() + strips.last().height)
    }

}
