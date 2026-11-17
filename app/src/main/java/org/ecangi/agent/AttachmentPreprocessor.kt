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

    suspend fun image(uri: Uri, maxSide: Int = 3072): ByteArray =
        withContext(Dispatchers.IO) {
            require(maxSide in 256..4096)
            // Some document providers expose a non-repeatable stream. Copy once,
            // then decode bounds and pixels from the same local file.
            val file = File.createTempFile("image-", ".bin", context.cacheDir)
            try {
                copyUriToFile(uri, file, 100L * 1024 * 1024)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
                    throw IOException("Cannot decode selected image (unsupported or damaged format)")
                val bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
                    inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }) ?: throw IOException("Image decoding failed")
                try { encodeScaled(bitmap, maxSide) } finally { bitmap.recycle() }
            } finally { file.delete() }
        }

    suspend fun pdf(uri: Uri, maxPages: Int = 200): Result =
        withContext(Dispatchers.IO) {
            require(maxPages in 1..1000)
            PDFBoxResourceLoader.init(context.applicationContext)
            val file = File.createTempFile("attachment-", ".pdf", context.cacheDir)
            try {
                copyUriToFile(uri, file, 100L * 1024 * 1024)
                val textPages = PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                    (1..minOf(doc.numberOfPages, maxPages)).map { page ->
                        PDFTextStripper().apply {
                            startPage = page
                            endPage = page
                        }.getText(doc).trim()
                    } to doc.numberOfPages
                }
                val pages = mutableListOf<Page>()
                // Render only pages without meaningful extractable text.
                // The temporary JPEG is bounded and never sends raw PDF bytes.
                if (textPages.first.any { it.length < 30 }) {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                        PdfRenderer(fd).use { renderer ->
                            textPages.first.forEachIndexed { index, text ->
                                if (text.length >= 30) {
                                    pages.add(Page(index + 1, text, null))
                                } else {
                                    renderer.openPage(index).use { page ->
                                        val ratio = minOf(2f, 1600f / max(page.width, page.height))
                                        val width = max(1, (page.width * ratio).roundToInt())
                                        val height = max(1, (page.height * ratio).roundToInt())
                                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                        try {
                                            bitmap.eraseColor(Color.WHITE)
                                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                            pages.add(Page(index + 1, text.ifBlank { null }, encodeScaled(bitmap, 1600)))
                                        } finally { bitmap.recycle() }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    textPages.first.forEachIndexed { index, text ->
                        pages.add(Page(index + 1, text, null))
                    }
                }
                Result(pages, textPages.second > maxPages)
            } finally { file.delete() }
        }

    private fun copyUriToFile(uri: Uri, destination: File, limit: Long) {
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Selected file is not accessible")
            input.use { source ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > limit) throw IOException("Attachment exceeds 100 MB local processing limit")
                        output.write(buffer, 0, count)
                    }
                }
            }
        } catch (e: SecurityException) {
            throw IOException("File access permission expired. Select the attachment again.", e)
        }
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
