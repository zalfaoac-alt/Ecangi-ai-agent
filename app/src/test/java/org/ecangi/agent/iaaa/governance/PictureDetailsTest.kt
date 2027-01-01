package org.ecangi.agent.iaaa.governance

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** PRC-18: the place and time of a photo do not leave with it, and the picture stays the same picture. */
class PictureDetailsTest {
    private val jpg = Base64.getDecoder().decode(JPG)
    private val png = Base64.getDecoder().decode(PNG)
    private fun text(bytes: ByteArray) = String(bytes, Charsets.ISO_8859_1)
    private fun raw(text: String) = text.toByteArray(Charsets.ISO_8859_1)
    private fun size(value: Int, bytes: Int) = ByteArray(bytes) { (value shr (8 * (bytes - 1 - it))).toByte() }
    private fun part(kind: Int, body: ByteArray) = byteArrayOf(0xFF.toByte(), kind.toByte()) + size(body.size + 2, 2) +
        body

    /** Exif with one entry for the way it is turned, written from either end, and a place behind it. */
    private fun exif(way: Int, little: Boolean = false): ByteArray {
        fun n(value: Int, bytes: Int) = size(value, bytes).let { if (little) it.reversedArray() else it }
        return raw("Exif\u0000\u0000" + if (little) "II" else "MM") + n(42, 2) + n(8, 4) + n(1, 2) +
            n(0x0112, 2) + n(3, 2) + n(1, 4) + n(way, 2) + n(0, 2) + n(0, 4) + raw("GPS 33.89 35.50 Samsung")
    }

    private fun jpeg(vararg parts: ByteArray) = parts.fold(jpg.copyOf(2)) { a, b -> a + b } + jpg.drop(2)

    @Test fun aJpegLosesPlaceTimeAndCommentsAndKeepsItsPicture() {
        val sent = PictureDetails.without(jpeg(part(0xE1, exif(1)), part(0xE1, raw("http://ns.adobe.com/xap/ Beirut")),
            part(0xED, raw("Photoshop author")), part(0xFE, raw("my comment")), part(0xE2, raw("ICC_PROFILE"))))
        listOf("GPS", "Samsung", "Beirut", "author", "comment", "Exif").forEach { assertFalse(it, it in text(sent)) }
        assertArrayEquals("its colours and every byte of the picture stay", jpeg(part(0xE2, raw("ICC_PROFILE"))), sent)
    }

    @Test fun aPhotoStoredSidewaysStaysUprightWhicheverWayItsNoteIsWritten() = listOf(false, true).forEach { little ->
        val sent = PictureDetails.without(jpeg(part(0xE1, exif(6, little))))
        assertFalse("GPS" in text(sent))
        assertTrue("the turn is kept", text(raw("Exif\u0000\u0000MM")) in text(sent))
        assertArrayEquals("behind the turn stands the same picture", jpg.copyOfRange(2, jpg.size),
            sent.copyOfRange(sent.size - jpg.size + 2, sent.size))
        val at = text(sent).indexOf("Exif") + 6 + 10
        assertArrayEquals(byteArrayOf(1, 0x12, 0, 3, 0, 0, 0, 1, 0, 6), sent.copyOfRange(at, at + 10))
        assertArrayEquals("a second time changes nothing", sent, PictureDetails.without(sent))
    }

    @Test fun aPngLosesItsWordsAndWhateverHangsBehindIt() {
        val plain = png
        val words = raw("Author\u0000Zed")
        val chunk = size(words.size, 4) + raw("tEXt") + words + ByteArray(4)
        val sent = PictureDetails.without(plain.copyOf(33) + chunk + plain.drop(33) + raw("hidden"))
        assertArrayEquals(plain, sent)
    }

    /** Phones hang a short video or a second photo, with its own place and time, behind the picture. */
    @Test fun aJpegLosesWhateverHangsBehindIt() {
        val hidden = raw("MotionPhoto") + jpeg(part(0xE1, exif(1))) + raw("Beirut")
        assertArrayEquals(jpg, PictureDetails.without(jpg + hidden))
        assertArrayEquals(jpg, PictureDetails.without(jpeg(part(0xE1, exif(1))) + hidden))
        fun marks(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
        // A filled zero, a restart mark and a second pass belong to the picture; only the last mark is its end.
        val passes = marks(0xFF, 0xD8) + part(0xDA, raw("a")) + marks(1, 0xFF, 0, 0xFF, 0xD3, 2, 0xFF) +
            part(0xDA, marks(0xFF, 0xD9)) + marks(3, 0xFF, 0xD9)
        assertArrayEquals(passes, PictureDetails.without(passes + raw("tail")))
        val cut = jpeg(part(0xE1, exif(1))).let { it.copyOf(it.size - 2) }
        assertArrayEquals("cut short: the details still go", jpg.copyOf(jpg.size - 2), PictureDetails.without(cut))
    }

    @Test fun aWebpLosesItsDetailsAndItsSizeIsRight() {
        fun part(kind: String, body: ByteArray) = raw(kind) + size(body.size, 4).reversedArray() + body +
            ByteArray(body.size % 2)
        val head = part("VP8X", byteArrayOf(0x1C) + ByteArray(9))
        val picture = part("VP8 ", ByteArray(20) { 7 })
        fun whole(body: ByteArray) = raw("RIFF") + size(body.size + 4, 4).reversedArray() + raw("WEBP") + body
        val sent = PictureDetails.without(whole(head + picture + part("EXIF", raw("GPS")) +
            part("XMP ", raw("Beirut"))))
        assertArrayEquals(whole(part("VP8X", byteArrayOf(0x10) + ByteArray(9)) + picture), sent)
    }

    @Test fun otherFilesAndDamagedOnesStayAsTheyAre() =
        listOf(raw("hello"), ByteArray(0), byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2), png.copyOf(40),
        raw("RIFF1234WEBPxx"))
            .forEach { assertArrayEquals(it, PictureDetails.without(it)) }

    private companion object {
        const val JPG = "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDABsSFBcUERsXFhceHBsgKEIrKCUlKFE6PTBCYFVlZF9VXVtqeJmBanGQc1tdhbWGkJ6jq62rZ4C8ybqmx5moq6T/2wBDARweHi" +
        "gjKE4rK06kbl1upKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKT/wAARCAADAAQDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAA" +
        "AAAAAAT/xAAWEAEBAQAAAAAAAAAAAAAAAAAAARH/xAAVAQEBAAAAAAAAAAAAAAAAAAAEBf/EABQRAQAAAAAAAAAAAAAAAAAAAAD/2gAMAwEAAhEDEQA/AJ5MATzn/9k="
        const val PNG = "iVBORw0KGgoAAAANSUhEUgAAAAQAAAADCAIAAAA7ljmRAAAAGUlEQVR4nGNcFcoAB0wMDAxhq/9DOIzIMgBbCgQDAg/u3AAAAABJRU5ErkJggg=="
    }
}
