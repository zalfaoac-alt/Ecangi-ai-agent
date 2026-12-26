package org.ecangi.agent.cleanv2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.ecangi.agent.iaaa.perf.MemoryRoom
import org.ecangi.agent.iaaa.photos.PhotoEdit
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * IMG-07, 08, 09, 15: a picture upright and sharp enough to read. A long screenshot becomes overlapping pieces instead
 * of a thread too thin to read, and what leaves the phone is drawn anew, without the place, date or phone of the photo.
 */
internal object VisionPicture {
    data class Piece(val x: Int, val y: Int, val width: Int, val height: Int)

    private const val LONG = 2.6
    private const val PIECE = 2.0
    private const val MOST = 8
    private const val OVERLAP = 0.06
    private const val QUALITY = 85
    private const val PIXELS = 24_000_000L

    /** Pure: the whole picture, or pieces of a very long one that share a small strip with their neighbour. */
    fun pieces(width: Int, height: Int): List<Piece> {
        require(width > 0 && height > 0)
        val short = minOf(width, height)
        val long = maxOf(width, height)
        if (long < short * LONG) return listOf(Piece(0, 0, width, height))
        val shared = (short * PIECE * OVERLAP).toInt()
        val step = maxOf((short * PIECE).toInt(), (long + MOST - 1) / MOST)
        return (0 until long step step).map { start ->
            val from = maxOf(0, start - shared)
            val length = minOf(long, start + step) - from
            if (height >= width) Piece(0, from, width, length) else Piece(from, 0, length, height)
        }
    }

    /** Pure: the size to send, never larger than the picture itself. */
    fun fitted(width: Int, height: Int): Pair<Int, Int> = PhotoEdit.fit(width, height, SIDE)

    /** Width and height as he sees the picture. */
    fun size(open: () -> InputStream): Pair<Int, Int> {
        val bounds = bounds(open)
        val turned = PhotoEdit.orientation(open, bounds.outMimeType).rotation % HALF_TURN != 0
        return if (turned) bounds.outHeight to bounds.outWidth else bounds.outWidth to bounds.outHeight
    }

    fun jpegs(file: File): List<ByteArray> = jpegs({ file.inputStream() })

    fun jpegs(open: () -> InputStream, active: () -> Unit = {}): List<ByteArray> {
        val whole = upright(open)
        return try {
            pieces(whole.width, whole.height).map { active(); jpeg(cut(whole, it)) { made -> made !== whole } }
        } finally {
            whole.recycle()
        }
    }

    /** One picture whatever its shape, for a model that takes a single one. */
    fun whole(file: File): ByteArray = jpeg(upright { file.inputStream() }) { true }

    /** One piece as a picture for the screen. */
    fun piece(file: File, number: Int): Bitmap {
        val whole = upright { file.inputStream() }
        val part = cut(whole, pieces(whole.width, whole.height).let { it[number.coerceIn(0, it.lastIndex)] })
        if (part !== whole) whole.recycle()
        return part
    }

    private fun cut(whole: Bitmap, piece: Piece): Bitmap =
        Bitmap.createBitmap(whole, piece.x, piece.y, piece.width, piece.height)

    private fun bounds(open: () -> InputStream) = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        open().use { BitmapFactory.decodeStream(it, null, this) }
        require(outWidth > 0 && outHeight > 0) { "Unsupported or corrupt image" }
    }

    private fun upright(open: () -> InputStream): Bitmap {
        val bounds = bounds(open)
        val options = BitmapFactory.Options()
            .apply { inSampleSize = PhotoEdit.sampleSize(bounds.outWidth, bounds.outHeight, MemoryRoom.pixels(PIXELS)) }
        val raw = requireNotNull(open().use { BitmapFactory.decodeStream(it, null, options) }) { "Could not decode image" }
        val turned = PhotoEdit.orient(raw, PhotoEdit.orientation(open, bounds.outMimeType))
        if (turned !== raw) raw.recycle()
        return turned
    }

    private fun jpeg(bitmap: Bitmap, mine: (Bitmap) -> Boolean): ByteArray {
        val (width, height) = fitted(bitmap.width, bitmap.height)
        val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
        return try {
            ByteArrayOutputStream().also {
                check(scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, it)) { "Image compression failed" }
            }.toByteArray()
        } finally {
            if (scaled !== bitmap) scaled.recycle()
            if (mine(bitmap)) bitmap.recycle()
        }
    }

    private const val SIDE = 2048
    private const val HALF_TURN = 180
}
