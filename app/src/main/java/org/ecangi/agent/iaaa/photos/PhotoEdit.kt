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
                    val grey: Boolean = false, val format: String = "jpeg", val quality: Int = 90,
                    val brightness: Int = 0, val contrast: Int = 0, val cover: List<List<Double>> = emptyList()) {
        val mime: String get() = "image/$format"
    }

    const val WORDS = "rotate 90/180/270, flip, crop [left,top,right,bottom %], cover [[left,top,right,bottom %]] (black " +
        "boxes that hide a face or a number for good), brightness and contrast -100 to 100, max_side (resize), grey, " +
        "format jpeg/png/webp, quality 10-100 (compress)."
    const val INPUT = """"rotate":{"type":"integer"},"flip":{"type":"boolean"},"crop":{"type":"array","items":{"type":"number"}},
        "cover":{"type":"array","items":{"type":"array","items":{"type":"number"}}},"brightness":{"type":"integer"},
        "contrast":{"type":"integer"},"max_side":{"type":"integer"},"grey":{"type":"boolean"},
        "format":{"type":"string"},"quality":{"type":"integer"}"""

    /** {"rotate":90,"flip":true,"crop":[left,top,right,bottom in %],"max_side":1600,"grey":true,"format":"png|jpeg|webp","quality":80} */
    fun parse(o: JSONObject): Plan {
        val rotate = integer(o, "rotate", 0).let { ((it % 360) + 360) % 360 }
        require(rotate % 90 == 0) { "rotate must be 90, 180 or 270" }
        val crop = array(o, "crop")?.let { box(it, "crop") }
        val cover = array(o, "cover")?.let { a ->
            (0 until a.length()).map { box(a.getJSONArray(it), "cover") }
        }.orEmpty()
        val format = (if (o.has("format")) {
            requireNotNull(o.opt("format") as? String) { "format must be text" }
        } else "jpeg").lowercase().let { if (it == "jpg") "jpeg" else it }
        require(format in setOf("jpeg", "png", "webp")) { "format is jpeg, png or webp" }
        val maxSide = if (o.has("max_side")) integer(o, "max_side", 0).also {
            require(it in 64..8000) { "max_side 64..8000" }
        } else null
        return Plan(rotate, flag(o, "flip"), crop, maxSide, flag(o, "grey"), format,
            integer(o, "quality", 90).coerceIn(10, 100), integer(o, "brightness", 0).coerceIn(-100, 100),
            integer(o, "contrast", 0).coerceIn(-100, 100), cover)
    }

    private fun integer(o: JSONObject, key: String, default: Int): Int {
        if (!o.has(key)) return default
        val value = o.opt(key)
        require(value is Int || value is Long) { "$key must be an integer" }
        val number = (value as Number).toLong()
        require(number in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { "$key outside integer range" }
        return number.toInt()
    }

    private fun flag(o: JSONObject, key: String): Boolean =
        if (!o.has(key)) false else requireNotNull(o.opt(key) as? Boolean) { "$key must be boolean" }

    private fun array(o: JSONObject, key: String): org.json.JSONArray? =
        if (!o.has(key)) null else requireNotNull(o.optJSONArray(key)) { "$key must be an array" }

    /** Pure: the four corners of a box in pixels, always holding the whole box. */
    internal fun pixels(box: List<Double>, w: Int, h: Int): List<Int> = listOf(
        kotlin.math.floor(w * box[0] / 100).toInt(), kotlin.math.floor(h * box[1] / 100).toInt(),
        kotlin.math.ceil(w * box[2] / 100).toInt(), kotlin.math.ceil(h * box[3] / 100).toInt())

    /** Pure: one row of colour numbers for light and contrast; 0 and 0 change nothing. */
    internal fun light(p: Plan): FloatArray {
        val k = 1f + p.contrast / 100f
        val shift = 127.5f * (1 - k) + 127.5f * p.brightness / 100f
        return floatArrayOf(k, 0f, 0f, 0f, shift, 0f, k, 0f, 0f, shift, 0f, 0f, k, 0f, shift, 0f, 0f, 0f, 1f, 0f)
    }

    fun extension(p: Plan) = if (p.format == "jpeg") "jpg" else p.format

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
        // Two ARGB bitmaps (kept outside this heap since Android 8), so a 12-megapixel photo keeps its full size.
        val budget = (available / 12).coerceAtLeast(1)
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
            if (p.cover.isNotEmpty()) replace(b.copy(Bitmap.Config.ARGB_8888, true).also { c ->
                p.cover.map { pixels(it, c.width, c.height) }.forEach { corners ->
                    val (left, top) = corners
                    val (right, bottom) = corners.drop(2)
                    Canvas(c).drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), Paint())
                }
            })
            p.crop?.let { c ->
                val x = (b.width * c[0] / 100).toInt(); val y = (b.height * c[1] / 100).toInt()
                replace(Bitmap.createBitmap(b, x, y, maxOf(1, (b.width * c[2] / 100).toInt() - x), maxOf(1, (b.height * c[3] / 100).toInt() - y)))
            }
            if (p.rotate != 0 || p.flip) replace(Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply {
                if (p.flip) postScale(-1f, 1f); if (p.rotate != 0) postRotate(p.rotate.toFloat()) }, true))
            val (w, h) = fit(b.width, b.height, p.maxSide)
            if (w != b.width || h != b.height) replace(Bitmap.createScaledBitmap(b, w, h, true))
            if (p.grey || p.brightness != 0 || p.contrast != 0)
                replace(Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { g ->
                    val colours = ColorMatrix().apply {
            if (p.grey) setSaturation(0f)
            postConcat(ColorMatrix(light(p)))
        }
                    Canvas(g).drawBitmap(b, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(colours) }) })
            val fmt = when (p.format) { "png" -> Bitmap.CompressFormat.PNG; "webp" -> Bitmap.CompressFormat.valueOf("WEBP"); else -> Bitmap.CompressFormat.JPEG }
            active()
            check(b.compress(fmt, p.quality, out)) { "could not save the picture" }
            active()
            return Output(b.width, b.height, sample)
        } finally { b.recycle() }
    }
}

private fun box(a: org.json.JSONArray, name: String): List<Double> {
    val b = (0 until a.length()).map {
        requireNotNull(a.opt(it) as? Number) { "$name coordinates must be numbers" }.toDouble()
    }
    require(b.size == 4 && b.all { it in 0.0..100.0 } && b[0] < b[2] && b[1] < b[3]) { "$name is [left,top,right,bottom] in percent" }
    return b
}
