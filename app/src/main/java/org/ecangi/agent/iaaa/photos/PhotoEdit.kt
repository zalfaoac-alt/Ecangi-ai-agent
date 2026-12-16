package org.ecangi.agent.iaaa.photos

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import org.json.JSONObject
import androidx.exifinterface.media.ExifInterface

/**
 * Edits a photo into a NEW picture (Pictures/Eagle edits): rotate, flip, crop, resize, grey, change format or
 * compress. The original stays exactly as it was. Parsing is pure (tested); drawing uses Android's bitmaps.
 */
object PhotoEdit {
    data class Plan(val rotate: Int = 0, val flip: Boolean = false, val crop: List<Double>? = null, val maxSide: Int? = null,
                    val grey: Boolean = false, val format: String = "jpeg", val quality: Int = 90)

    /** {"rotate":90,"flip":true,"crop":[left,top,right,bottom in %],"max_side":1600,"grey":true,"format":"png|jpeg|webp","quality":80} */
    fun parse(o: JSONObject): Plan {
        val rotate = o.optInt("rotate", 0).let { ((it % 360) + 360) % 360 }
        require(rotate % 90 == 0) { "rotate must be 90, 180 or 270" }
        val crop = o.optJSONArray("crop")?.let { a -> (0 until a.length()).map { a.getDouble(it) } }
        require(crop == null || (crop.size == 4 && crop.all { it in 0.0..100.0 } && crop[0] < crop[2] && crop[1] < crop[3])) { "crop is [left,top,right,bottom] in percent" }
        val format = o.optString("format", "jpeg").lowercase().let { if (it == "jpg") "jpeg" else it }
        require(format in setOf("jpeg", "png", "webp")) { "format is jpeg, png or webp" }
        val maxSide = if (o.has("max_side")) o.getInt("max_side").also { require(it in 64..8000) { "max_side 64..8000" } } else null
        return Plan(rotate, o.optBoolean("flip"), crop, maxSide, o.optBoolean("grey"), format, o.optInt("quality", 90).coerceIn(10, 100))
    }

    fun extension(p: Plan) = if (p.format == "jpeg") "jpg" else p.format
    fun mime(p: Plan) = "image/" + p.format

    /** Pure: the new size for [maxSide] keeping the shape. */
    fun fit(w: Int, h: Int, maxSide: Int?): Pair<Int, Int> {
        if (maxSide == null || maxOf(w, h) <= maxSide) return w to h
        val k = maxSide.toDouble() / maxOf(w, h)
        return maxOf(1, (w * k).toInt()) to maxOf(1, (h * k).toInt())
    }

    data class Output(val width: Int, val height: Int, val sample: Int)

    internal data class Orientation(val rotation: Int, val flipped: Boolean)

    /** Read metadata with AndroidX, without changing the original or buffering the compressed file. */
    internal fun orientation(open: () -> java.io.InputStream, mime: String?): Orientation {
        if (mime == null || !ExifInterface.isSupportedMimeType(mime)) return Orientation(0, false)
        return open().use { input ->
            val exif = ExifInterface(input)
            Orientation(exif.rotationDegrees, exif.isFlipped)
        }
    }

    /** EXIF defines a horizontal flip first, followed by clockwise rotation. */
    internal fun orient(bitmap: Bitmap, o: Orientation): Bitmap {
        if (o.rotation == 0 && !o.flipped) return bitmap
        val matrix = Matrix().apply {
            if (o.flipped) postScale(-1f, 1f)
            if (o.rotation != 0) postRotate(o.rotation.toFloat())
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    /** Power-of-two sampling bounds decoded pixels, including very wide/tall sources. */
    internal fun sampleSize(w: Int, h: Int, pixelBudget: Long): Int {
        require(w > 0 && h > 0 && pixelBudget > 0)
        var sample = 1
        while (((w.toLong() + sample - 1) / sample) * ((h.toLong() + sample - 1) / sample) > pixelBudget) {
            check(sample <= Int.MAX_VALUE / 2) { "Image exceeds safe decoder range" }
            sample *= 2
        }
        return sample
    }

    fun apply(bytes: ByteArray, p: Plan, out: java.io.OutputStream) {
        apply({ bytes.inputStream() }, p, out)
    }

    fun apply(open: () -> java.io.InputStream, p: Plan, out: java.io.OutputStream,
              active: () -> Unit = {}): Output {
        active()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        val runtime = Runtime.getRuntime()
        val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
        // Reserve space for two ARGB bitmaps, decoder/encoder and the rest of the app.
        val budget = (available / 32).coerceAtLeast(1)
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, budget)
        active()
        val orientation = orientation(open, bounds.outMimeType)
        active()
        var b = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) } ?: error("not a picture")
        fun replace(next: Bitmap) {
            if (next !== b) { b.recycle(); b = next }
            active()
        }
        try {
            active()
            // Crop coordinates and user rotations are relative to the displayed source, not raw sensor rows.
            replace(orient(b, orientation))
            p.crop?.let { c ->
                val x = (b.width * c[0] / 100).toInt(); val y = (b.height * c[1] / 100).toInt()
                replace(Bitmap.createBitmap(b, x, y, maxOf(1, (b.width * c[2] / 100).toInt() - x), maxOf(1, (b.height * c[3] / 100).toInt() - y)))
            }
            if (p.rotate != 0 || p.flip) replace(Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply {
                if (p.flip) postScale(-1f, 1f); if (p.rotate != 0) postRotate(p.rotate.toFloat()) }, true))
            val (w, h) = fit(b.width, b.height, p.maxSide)
            if (w != b.width || h != b.height) replace(Bitmap.createScaledBitmap(b, w, h, true))
            if (p.grey) replace(Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { g ->
                Canvas(g).drawBitmap(b, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) }) })
            val fmt = when (p.format) { "png" -> Bitmap.CompressFormat.PNG; "webp" -> @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP; else -> Bitmap.CompressFormat.JPEG }
            active()
            check(b.compress(fmt, p.quality, out)) { "could not save the picture" }
            active()
            return Output(b.width, b.height, sample)
        } finally { b.recycle() }
    }
}
