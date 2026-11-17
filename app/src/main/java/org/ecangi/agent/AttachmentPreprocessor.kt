package org.ecangi.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Bounded local preprocessing. Does not claim OCR or vision capabilities.
 * Image bytes must be routed to a separately configured vision-capable provider.
 */
class AttachmentPreprocessor(private val context: Context) {
    data class Page(val number: Int, val extractedText: String?, val jpeg: ByteArray?)
    data class Result(val pages: List<Page>, val truncated: Boolean)

    suspend fun image(uri: Uri, maxSide: Int = 1600): ByteArray =
        withContext(Dispatchers.IO) {
            require(maxSide in 256..2048)
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                ?: throw IOException("Cannot open image")
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid image" }
            val sample = sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
            val bitmap = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                })
            } ?: throw IOException("Image decoding failed")
            try { encodeScaled(bitmap, maxSide) } finally { bitmap.recycle() }
        }

    suspend fun pdf(uri: Uri, maxPages: Int = 12): Result =
        withContext(Dispatchers.IO) {
            require(maxPages in 1..50)
            PDFBoxResourceLoader.init(context.applicationContext)
            val file = File.createTempFile("attachment-", ".pdf", context.cacheDir)
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 30L * 1024 * 1024)
                                throw IOException("PDF exceeds 30 MB preprocessing limit")
                            output.write(buffer, 0, count)
                        }
                    }
                } ?: throw IOException("Cannot open PDF")
                val textPages = PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                    (1..minOf(doc.numberOfPages, maxPages)).map { page ->
                        PDFTextStripper().apply {
                            startPage = page
                            endPage = page
                        }.getText(doc).trim()
                    } to doc.numberOfPages
                }
                val results = mutableListOf<Page>()
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        val count = minOf(renderer.pageCount, maxPages)
                        for (index in 0 until count) {
                            val extracted = textPages.first.getOrNull(index).orEmpty()
                            if (extracted.length >= 30) {
                                results.add(Page(index + 1, extracted, null))
                            } else {
                                renderer.openPage(index).use { page ->
                                    val scale = minOf(2f, 1600f / max(page.width, page.height))
                                    val width = max(1, (page.width * scale).roundToInt())
                                    val height = max(1, (page.height * scale).roundToInt())
                                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
                                    try {
                                        bitmap.eraseColor(Color.WHITE)
                                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        results.add(Page(index + 1, extracted.ifBlank { null }, encodeScaled(bitmap, 1600)))
                                    } finally { bitmap.recycle() }
                                }
                            }
                        }
                    }
                }
                Result(results, textPages.second > maxPages)
            } finally { file.delete() }
        }

    companion object {
        internal fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
            require(width > 0 && height > 0 && maxSide > 0)
            var sample = 1
            while (max(width / sample, height / sample) > maxSide && sample <= 1024) {
                sample *= 2
            }
            return sample
        }

        private fun encodeScaled(source: Bitmap, maxSide: Int): ByteArray {
            val ratio = minOf(1f, maxSide.toFloat() / max(source.width, source.height))
            val width = max(1, (source.width * ratio).roundToInt())
            val height = max(1, (source.height * ratio).roundToInt())
            val scaled = if (width == source.width && height == source.height) source
                         else Bitmap.createScaledBitmap(source, width, height, true)
            try {
                return ByteArrayOutputStream().use { output ->
                    if (!scaled.compress(Bitmap.CompressFormat.JPEG, 82, output))
                        throw IOException("JPEG encoding failed")
                    output.toByteArray()
                }
            } finally {
                if (scaled !== source) scaled.recycle()
            }
        }
    }
}
