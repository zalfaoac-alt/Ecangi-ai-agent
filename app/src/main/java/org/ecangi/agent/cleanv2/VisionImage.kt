package org.ecangi.agent.cleanv2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.GeminiBusy
import org.ecangi.agent.iaaa.GeminiKeyMissing
import org.ecangi.agent.iaaa.GeminiModelUnavailable
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

internal class ImageAnalysisIssue(val reason: Reason) : IOException(reason.name) {
    enum class Reason { UNSUPPORTED, CORRUPT, TOO_LARGE, SEND_FAILED }
}

/** Local decode and bounded encoding finish before any network request can start. */
internal object VisionImage {
    private val mimeTypes = setOf("image/jpeg", "image/png", "image/webp")
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp")
    private val otherImageExtensions = setOf("gif", "bmp", "tif", "tiff", "heic", "heif", "avif", "svg", "ico")
    private const val MAX_FILE = 20L * 1024 * 1024
    private const val MAX_SIDE = 32_768
    private const val MAX_PIXELS = 120_000_000L
    private const val DECODE_SIDE = 2048
    private const val MAX_UPLOAD = 4 * 1024 * 1024

    fun looksLikeImage(name: String): Boolean = name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
        .let { it in imageExtensions || it in otherImageExtensions }
    fun supportedName(name: String): Boolean = name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in imageExtensions

    fun sample(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) throw ImageAnalysisIssue(ImageAnalysisIssue.Reason.CORRUPT)
        if (maxOf(width, height) > MAX_SIDE || width.toLong() * height > MAX_PIXELS)
            throw ImageAnalysisIssue(ImageAnalysisIssue.Reason.TOO_LARGE)
        var value = 1
        while ((maxOf(width, height) + value - 1) / value > DECODE_SIDE) value *= 2
        return value
    }

    fun dimensions(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0)
        val scale = minOf(1.0, 1600.0 / maxOf(width, height))
        return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
    }

    suspend fun <T> withDecoded(file: File, use: (Bitmap) -> T): T {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        if (org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get()) throw CancellationException("Stopped by the owner")
        if (!supportedName(file.name)) throw ImageAnalysisIssue(ImageAnalysisIssue.Reason.UNSUPPORTED)
        if (file.length() > MAX_FILE) throw ImageAnalysisIssue(ImageAnalysisIssue.Reason.TOO_LARGE)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val reduction = sample(bounds.outWidth, bounds.outHeight)
        if (bounds.outMimeType !in mimeTypes) throw ImageAnalysisIssue(ImageAnalysisIssue.Reason.UNSUPPORTED)
        val owned = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Bitmap, Boolean>())
        fun own(bitmap: Bitmap): Bitmap = bitmap.also { owned.add(it) }
        try {
            ctx.ensureActive()
            val original = own(BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
                inSampleSize = reduction
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }) ?: throw ImageAnalysisIssue(ImageAnalysisIssue.Reason.CORRUPT))
            val exif = runCatching { ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            val transform = Matrix().apply {
                when (exif) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                    ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
                }
            }
            val oriented = if (transform.isIdentity) original else
                own(Bitmap.createBitmap(original, 0, 0, original.width, original.height, transform, true))
            val (w, h) = dimensions(oriented.width, oriented.height)
            val scaled = if (w == oriented.width && h == oriented.height) oriented else
                own(Bitmap.createScaledBitmap(oriented, w, h, true))
            ctx.ensureActive()
            return use(scaled).also { ctx.ensureActive() }
        } catch (_: OutOfMemoryError) {
            throw ImageAnalysisIssue(ImageAnalysisIssue.Reason.TOO_LARGE)
        } finally { owned.forEach { it.recycle() } }
    }

    suspend fun analyze(file: File, question: String, request: suspend (List<ByteArray>, String) -> String): String {
        val bytes = withDecoded(file) { bitmap ->
            ByteArrayOutputStream().use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out))
                    throw ImageAnalysisIssue(ImageAnalysisIssue.Reason.CORRUPT)
                if (out.size() !in 1..MAX_UPLOAD) throw ImageAnalysisIssue(ImageAnalysisIssue.Reason.TOO_LARGE)
                out.toByteArray()
            }
        }
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        return try {
            val response = request(listOf(bytes), question)
            ctx.ensureActive()
            response.takeIf { it.isNotBlank() } ?: throw ImageAnalysisIssue(ImageAnalysisIssue.Reason.SEND_FAILED)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ctx.ensureActive()
            if (e is GeminiKeyMissing || e is GeminiBusy || e is GeminiModelUnavailable ||
                e.message?.startsWith("Gemini Vision HTTP 40") == true) throw e
            throw ImageAnalysisIssue(ImageAnalysisIssue.Reason.SEND_FAILED)
        }
    }
}
