package org.ecangi.agent.cleanv2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A local, downsampled preview of the exact URI chosen through Android SAF. */
@Composable
fun AttachmentPreviewRow(uris: List<Uri>, enabled: Boolean, onRemove: (Uri) -> Unit) {
    if (uris.isEmpty()) return
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("Review attachments • Send confirms use of selected files",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            uris.forEach { uri ->
                key(uri) {
                    val details = remember(uri) { previewDetails(context, uri) }
                    val thumbnail by produceState<Bitmap?>(initialValue = null, key1 = uri) {
                        value = withContext(Dispatchers.IO) {
                            try { safeThumbnail(context, uri, details.second) }
                            catch (_: Exception) { null }
                        }
                    }
                    ElevatedCard(Modifier.width(142.dp)) {
                        Column(Modifier.padding(7.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.fillMaxWidth().height(82.dp),
                                contentAlignment = Alignment.Center) {
                                if (thumbnail != null) {
                                    Image(bitmap = requireNotNull(thumbnail).asImageBitmap(),
                                        contentDescription = "Preview of " + details.first,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize())
                                } else {
                                    Text(if (details.second == "application/pdf") "PDF"
                                        else if (details.second.startsWith("image/")) "Image"
                                        else "Document",
                                        style = MaterialTheme.typography.titleMedium)
                                }
                            }
                            Text(details.first, maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall)
                            TextButton(onClick = { onRemove(uri) }, enabled = enabled) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun previewDetails(context: Context, uri: Uri): Pair<String, String> {
    val mime = context.contentResolver.getType(uri).orEmpty()
    val display = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),
            null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Exception) { null }
    return (display?.take(120) ?: "Selected file") to mime
}

private fun safeThumbnail(context: Context, uri: Uri, mime: String): Bitmap? {
    val resolver = context.contentResolver
    if (mime == "application/pdf") {
        val fd = resolver.openFileDescriptor(uri, "r") ?: return null
        return fd.use {
            PdfRenderer(it).use { renderer ->
                if (renderer.pageCount < 1) return@use null
                renderer.openPage(0).use { page ->
                    val height = (192f * page.height / page.width.coerceAtLeast(1))
                        .toInt().coerceIn(96, 300)
                    Bitmap.createBitmap(192, height, Bitmap.Config.ARGB_8888).apply {
                        eraseColor(android.graphics.Color.WHITE)
                        page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
    }
    if (!mime.startsWith("image/")) return null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        try { return resolver.loadThumbnail(uri, Size(192, 160), null) }
        catch (_: Exception) { /* Try bounded bitmap decoding below. */ }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, bounds)
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > 256 || bounds.outHeight / sample > 256) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, opts)
    }
}
