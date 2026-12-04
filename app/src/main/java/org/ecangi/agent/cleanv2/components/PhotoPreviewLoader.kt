package org.ecangi.agent.cleanv2.components

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileNotFoundException
import kotlin.coroutines.resume

/** Keep the first bounded set of unique content references; fallback pickers may ignore the requested max. */
internal const val PHOTO_PREVIEW_MAX_ITEMS = 12

internal fun <T> boundedPhotoSelection(items: List<T>, allowed: (T) -> Boolean): List<T> =
    items.asSequence().take(PHOTO_PREVIEW_MAX_ITEMS * 2).filter(allowed).distinct()
        .take(PHOTO_PREVIEW_MAX_ITEMS).toList()

internal sealed interface PhotoPreview {
    data class Ready(val image: Bitmap) : PhotoPreview
    enum class Unavailable : PhotoPreview { NOT_SUPPORTED, NOT_ALLOWED, UNREADABLE, TIMEOUT }
}

/** Foreground only: asks the authorized provider for a thumbnail, with no original stream, copy, or write. */
internal object PhotoPreviewLoader {
    const val MAX_SIDE = 320
    private const val MAX_BYTES = MAX_SIDE * MAX_SIDE * 4
    private const val TIMEOUT_MS = 8_000L
    // Rate-limit stalled providers even when they fail to honor CancellationSignal.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val decoding = Dispatchers.IO.limitedParallelism(2)

    suspend fun load(resolver: ContentResolver, uri: Uri): PhotoPreview {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return PhotoPreview.Unavailable.NOT_ALLOWED
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return PhotoPreview.Unavailable.NOT_SUPPORTED
        return withTimeoutOrNull(TIMEOUT_MS) { requestThumbnail(resolver, uri) }
            ?: PhotoPreview.Unavailable.TIMEOUT
    }

    private suspend fun requestThumbnail(resolver: ContentResolver, uri: Uri): PhotoPreview =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { runCatching { signal.cancel() } }
            decoding.dispatch(continuation.context, Runnable {
                if (!continuation.isActive) return@Runnable
                val result = try {
                    val thumbnail = resolver.loadThumbnail(uri, Size(MAX_SIDE, MAX_SIDE), signal)
                    if (thumbnail.width > MAX_SIDE || thumbnail.height > MAX_SIDE ||
                        thumbnail.allocationByteCount > MAX_BYTES) PhotoPreview.Unavailable.UNREADABLE
                    else PhotoPreview.Ready(thumbnail)
                } catch (_: SecurityException) {
                    PhotoPreview.Unavailable.NOT_ALLOWED
                } catch (_: FileNotFoundException) {
                    PhotoPreview.Unavailable.UNREADABLE
                } catch (_: OperationCanceledException) {
                    PhotoPreview.Unavailable.UNREADABLE
                } catch (_: java.io.IOException) {
                    PhotoPreview.Unavailable.UNREADABLE
                } catch (_: RuntimeException) {
                    PhotoPreview.Unavailable.UNREADABLE
                }
                if (continuation.isActive) continuation.resume(result)
            })
        }
}
