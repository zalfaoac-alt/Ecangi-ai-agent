package org.ecangi.agent.ocr

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.ecangi.agent.AttachmentPreprocessor
import org.ecangi.agent.SovereignDatabase
import org.ecangi.agent.cognitive.OfflineMemoryIndex
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OcrReceipt(
    val text: String,
    val indexedLocally: Boolean,
    val script: String = "Latin",
    val model: String = "ML Kit bundled text-recognition 16.0.1"
)

/**
 * Pure on-device OCR. The bundled Latin model works without internet.
 * The API does NOT provide reliable Arabic-script text recognition.
 * Only user-selected content URIs are accepted and no network requests occur.
 */
class OnDeviceOcr(private val context: Context, private val db: SovereignDatabase) {
    /** Recognize a locally rendered PDF-page JPEG without sending data to a provider. */
    suspend fun recognizeJpeg(jpeg: ByteArray): String = withContext(Dispatchers.IO) {
        require(jpeg.isNotEmpty() && jpeg.size <= 15 * 1024 * 1024)
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
            ?: error("OCR_PAGE_DECODE_FAILED")
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            suspendCancellableCoroutine<String> { continuation ->
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { result ->
                        if (continuation.isActive) continuation.resume(result.text.trim().take(12000))
                    }
                    .addOnFailureListener { error ->
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                    .addOnCanceledListener {
                        if (continuation.isActive) continuation.cancel(CancellationException("OCR cancelled"))
                    }
            }
        } finally {
            recognizer.close()
            bitmap.recycle()
        }
    }

    suspend fun recognizeAndIndex(uri: Uri): OcrReceipt = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "A user-selected Android document is required" }
        val type = context.contentResolver.getType(uri).orEmpty()
        require(type.startsWith("image/")) { "OCR requires a selected image" }
        val jpeg = AttachmentPreprocessor(context).image(uri, 1600)
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
            ?: error("IMAGE_DECODE_FAILED")
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val input = InputImage.fromBitmap(bitmap, 0)
            val text = suspendCancellableCoroutine<String> { continuation ->
                recognizer.process(input)
                    .addOnSuccessListener { result ->
                        if (continuation.isActive) continuation.resume(result.text.trim().take(12000))
                    }
                    .addOnFailureListener { error ->
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                    .addOnCanceledListener {
                        if (continuation.isActive) continuation.cancel(CancellationException("OCR cancelled"))
                    }
            }
            if (text.isBlank()) return@withContext OcrReceipt("", false)
            val saved = OfflineMemoryIndex(db).indexSelectedExcerpt(
                uri.toString(), "ON_DEVICE_OCR_LATIN (unverified transcription):\n" + text)
            OcrReceipt(text, saved)
        } finally {
            recognizer.close()
            bitmap.recycle()
        }
    }
}
