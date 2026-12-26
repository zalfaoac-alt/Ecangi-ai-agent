package org.ecangi.agent.cleanv2.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.FilePickerHelper
import org.ecangi.agent.cleanv2.tr

/** Largest power of two that keeps the decoded picture at least [target] pixels on its long side. */
internal fun thumbSampleSize(width: Int, height: Int, target: Int): Int {
    var sample = 1
    val long = maxOf(width, height)
    while (long / (sample * 2) >= target) sample *= 2
    return sample
}

/** EXIF orientation code → clockwise degrees (6 = 90, 3 = 180, 8 = 270). */
internal fun exifDegrees(orientation: Int): Int = when (orientation) { 6 -> 90; 3 -> 180; 8 -> 270; else -> 0 }

internal fun attachmentFile(filesDir: File, name: String): File = File(File(filesDir, "documents"), File(name).name)

/** ATT-15: the kind of the file and its size, «PDF · 1.4 MB»; a file that is gone shows its kind only. */
internal fun attachmentNote(kind: String, bytes: Long): String =
    if (bytes <= 0) kind else kind + " · " + OutputFiles.size(bytes)

/** The picture as he took it (phones store it sideways with a note), at least [target] pixels long; null when broken. */
internal fun uprightPicture(file: File, target: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0) return null
    val bitmap = BitmapFactory.decodeFile(file.absolutePath,
        BitmapFactory.Options().apply { inSampleSize = thumbSampleSize(bounds.outWidth, bounds.outHeight, target) })
        ?: return null
    // Phone photos are often stored sideways with a rotation note (EXIF): show them upright.
    val degrees = runCatching {
        exifDegrees(android.media.ExifInterface(file.absolutePath).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1))
    }.getOrDefault(0)
    if (degrees == 0) bitmap
    else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, android.graphics.Matrix().apply { postRotate(degrees.toFloat()) }, true)
}.getOrNull()

/**
 * The attached picture as a picture (not its file name): small in the message box and in the owner's bubble,
 * full screen on tap. Other files show a document icon with their name. [onRemove] adds an ✕ to take it off.
 */
@Composable
fun AttachmentThumb(name: String, sizeDp: Int, onRemove: (() -> Unit)? = null) {
    val context = LocalContext.current.applicationContext
    val file = remember(name) { attachmentFile(context.filesDir, name) }
    var full by remember(name) { mutableStateOf(false) }
    if (!FilePickerHelper.isImage(name)) {
        Row(Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
            .clickable { full = true }.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            fileCover(name, file, 36.dp)
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(name, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(attachmentNote(OutputFiles.label(name), file.length()), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
            if (onRemove != null) IconButton(onClick = onRemove, Modifier.size(48.dp)) { Icon(Icons.Default.Close, tr("إزالة المرفق")) }
        }
        if (full) fileViewer(file, onOutside = null) { full = false }
        return
    }
    var thumb by remember(name) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(name) { thumb = withContext(Dispatchers.IO) { uprightPicture(file, sizeDp * 3) } }
    Box {
        val image = thumb
        if (image != null) Image(image.asImageBitmap(), contentDescription = tr("الصورة المرفقة"),
            modifier = Modifier.size(sizeDp.dp).clip(RoundedCornerShape(12.dp)).clickable { full = true },
            contentScale = ContentScale.Crop)
        else Box(Modifier.size(sizeDp.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
        if (onRemove != null) IconButton(onClick = onRemove,
            Modifier.align(Alignment.TopEnd).padding(2.dp).size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface)) {
            Icon(Icons.Default.Close, tr("إزالة المرفق"), Modifier.size(16.dp))
        }
    }
    if (full) fileViewer(file, onOutside = null) { full = false }
}
