package org.ecangi.agent.iaaa.governance

import java.io.ByteArrayOutputStream

/**
 * PRC-18: a photo carries the place, the time and the phone it was taken with. They are cut out of the copy that leaves
 * the phone; the picture itself is not touched, and a photo stored sideways keeps the one note that turns it upright.
 * The file on his phone stays as it is. Anything that is not a whole JPEG, PNG or WebP is returned unchanged.
 */
internal object PictureDetails {
    private const val START_OF_SCAN = 0xDA
    private const val END_OF_PICTURE = 0xD9
    private val RESTARTS = 0xD0..0xD7
    private const val APP1 = 0xE1
    private const val COLOUR = 0xE2
    private const val ADOBE = 0xEE
    private const val APP_LAST = 0xEF
    private const val COMMENT = 0xFE
    private const val PNG_HEAD = 8
    private const val CHUNK_FRAME = 12
    private const val WEBP_HEAD = 12
    private const val WEBP_FLAGS_AT = 8
    private const val WEBP_DETAILS = 0x0C
    private const val UPRIGHT = 1
    private const val ORIENTATION = 0x0112
    private const val TIFF_ENTRY = 12
    private val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
    private val PNG_DETAILS = setOf("eXIf", "tEXt", "zTXt", "iTXt", "tIME")
    private val EXIF = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)

    fun without(bytes: ByteArray): ByteArray = runCatching {
        when {
            bytes.size > 2 && bytes.at(0) == MARK && bytes.at(1) == 0xD8 -> jpeg(bytes)
            bytes.startsWith(PNG) -> png(bytes)
            bytes.text(0) == "RIFF" && bytes.text(BYTE) == "WEBP" -> webp(bytes)
            else -> bytes
        }
    }.getOrDefault(bytes)

    private fun jpeg(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(bytes.size)
        out.write(bytes, 0, 2)
        turned(bytes)?.let { out.write(it) }
        var at = 2
        var kind = kindAt(bytes, at)
        while (kind != START_OF_SCAN) {
            // A mark after a mark is only filling: one step, nothing written.
            val end = if (kind == MARK) at + 1 else at + 2 + bytes.big(at + 2, 2)
            require(end <= bytes.size)
            if (kind != MARK && !detail(kind)) out.write(bytes, at, end - at)
            at = end
            kind = kindAt(bytes, at)
        }
        // A picture that was cut short has no end mark: all of it stays, and its details are gone all the same.
        out.write(bytes, at, runCatching { pictureEnd(bytes, at) }.getOrDefault(bytes.size) - at)
        return out.toByteArray()
    }

    /**
     * Where the picture that begins at [scan] ends. Phones hang a video, a second photo or notes behind it; none of that
     * is what he sees. In the drawn data a mark counts only when it is not a filled zero or a restart mark.
     */
    private fun pictureEnd(bytes: ByteArray, scan: Int): Int {
        var at = scan
        while (true) {
            val kind = kindAt(bytes, at)
            if (kind == END_OF_PICTURE) return at + 2
            at = if (kind == MARK) at + 1 else at + 2 + bytes.big(at + 2, 2)
            if (kind != START_OF_SCAN) continue
            while (bytes.at(at) != MARK || bytes.at(at + 1).let { it == 0 || it in RESTARTS }) at++
        }
    }

    private fun kindAt(bytes: ByteArray, at: Int): Int {
        require(bytes.at(at) == MARK)
        return bytes.at(at + 1)
    }

    /** Colours need APP2 and Adobe's APP14, and APP0 is the plain JFIF head; the others only tell about the photo. */
    private fun detail(kind: Int) = kind == COMMENT || kind in APP1..APP_LAST && kind != COLOUR && kind != ADOBE

    /** A new note with nothing in it but how the photo is turned; null when it is upright. */
    private fun turned(bytes: ByteArray): ByteArray? {
        val way = orientation(bytes)?.takeIf { it in UPRIGHT + 1..BYTE } ?: return null
        val tiff = byteArrayOf('M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8, 0, 1,
            1, 0x12, 0, 3, 0, 0, 0, 1, 0, way.toByte(), 0, 0, 0, 0, 0, 0)
        val size = 2 + EXIF.size + tiff.size
        return byteArrayOf(MARK.toByte(), APP1.toByte(), (size shr BYTE).toByte(), size.toByte()) + EXIF + tiff
    }

    private fun orientation(bytes: ByteArray): Int? {
        var at = 2
        while (at + 4 <= bytes.size && bytes.at(at) == MARK && bytes.at(at + 1) != START_OF_SCAN) {
            val size = bytes.big(at + 2, 2)
            if (bytes.at(at + 1) == APP1 && bytes.copyOfRange(at + 4, minOf(bytes.size, at + 4 + EXIF.size)).contentEquals(EXIF))
                return runCatching { way(bytes.copyOfRange(at + 4 + EXIF.size, at + 2 + size)) }.getOrNull()
            at += 2 + size
        }
        return null
    }

    private fun way(tiff: ByteArray): Int? {
        val little = tiff.at(0) == 'I'.code
        fun number(at: Int, size: Int) = if (little) tiff.little(at, size) else tiff.big(at, size)
        val table = number(4, 4)
        return (0 until number(table, 2)).map { table + 2 + it * TIFF_ENTRY }.firstOrNull { number(it, 2) == ORIENTATION }
            ?.let { number(it + BYTE, 2) }
    }

    private fun png(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(bytes.size)
        out.write(bytes, 0, PNG_HEAD)
        var at = PNG_HEAD
        while (at < bytes.size) {
            val end = at + CHUNK_FRAME + bytes.big(at, 4)
            require(end in at + 1..bytes.size)
            val kind = bytes.text(at + 4)
            if (kind !in PNG_DETAILS) out.write(bytes, at, end - at)
            at = end
            if (kind == "IEND") break   // whatever is hung on behind the picture stays here
        }
        return out.toByteArray()
    }

    private fun webp(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(bytes.size)
        out.write(bytes, 0, WEBP_HEAD)
        var at = WEBP_HEAD
        while (at + BYTE <= bytes.size) {
            val size = bytes.little(at + 4, 4)
            val end = minOf(at + BYTE + size + size % 2, bytes.size)
            require(size >= 0 && end > at)
            val part = bytes.copyOfRange(at, end)
            val kind = bytes.text(at)
            if (kind == "VP8X") part[WEBP_FLAGS_AT] = (part.at(WEBP_FLAGS_AT) and WEBP_DETAILS.inv()).toByte()
            if (kind != "EXIF" && kind != "XMP ") out.write(part)
            at = end
        }
        require(at == bytes.size && at > WEBP_HEAD)
        val all = out.toByteArray()
        repeat(4) { all[4 + it] = ((all.size - BYTE) shr (BYTE * it)).toByte() }
        return all
    }
}

private const val MARK = 0xFF
private const val BYTE = 8

private fun ByteArray.at(i: Int) = this[i].toInt() and MARK
private fun ByteArray.big(from: Int, size: Int) = (0 until size).fold(0) { sum, i -> (sum shl BYTE) or at(from + i) }
private fun ByteArray.little(from: Int, size: Int) = (size - 1 downTo 0).fold(0) { sum, i -> (sum shl BYTE) or at(from + i) }
private fun ByteArray.text(from: Int) = if (size < from + 4) "" else String(this, from, 4, Charsets.ISO_8859_1)
private fun ByteArray.startsWith(head: ByteArray) = size >= head.size && copyOf(head.size).contentEquals(head)
