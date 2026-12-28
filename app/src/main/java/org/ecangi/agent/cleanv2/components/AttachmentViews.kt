package org.ecangi.agent.cleanv2.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.BrokenImage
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.io.File
import org.ecangi.agent.cleanv2.FilePickerHelper
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.photos.PhotoEdit

/** Largest power of two that keeps the decoded picture at least [target] pixels on its long side. */
internal fun thumbSampleSize(width: Int, height: Int, target: Int): Int {
    var sample = 1
    val long = maxOf(width, height)
    while (long / (sample * 2) >= target) sample *= 2
    return sample
}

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
    // Phone photos are often stored sideways or mirrored with a note (EXIF): shown as the model gets them too.
    runCatching { PhotoEdit.orient(bitmap, PhotoEdit.orientation({ file.inputStream() }, bounds.outMimeType)) }.getOrDefault(bitmap)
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
    // Before sending, a picture says its name, kind and size like every other file (ATT-15).
    if (!FilePickerHelper.isImage(name) || onRemove != null) {
        Row(Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
            .clickable { full = true }.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            fileCover(name, file, if (FilePickerHelper.isImage(name)) 56.dp else 36.dp)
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
    var broken by remember(name) { mutableStateOf(false) }
    LaunchedEffect(name) {
        thumb = offMain { uprightPicture(file, sizeDp * 3) }
        broken = thumb == null
    }
    Box {
        val image = thumb
        if (image != null) Image(image.asImageBitmap(), contentDescription = tr("الصورة المرفقة") + ": " + name,
            modifier = Modifier.size(sizeDp.dp).clip(RoundedCornerShape(12.dp)).clickable(
                onClickLabel = tr("عرض الصورة"), role = androidx.compose.ui.semantics.Role.Button) { full = true },
            contentScale = ContentScale.Crop)
        else if (broken) brokenPicture(name, sizeDp) { full = true }
        else Box(Modifier.size(sizeDp.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
    }
    if (full) fileViewer(file, onOutside = null) { full = false }
}

/** PRV-15: a sent picture that is gone or damaged says so in its place; a tap opens the viewer with the exact reason. */
@Composable
private fun brokenPicture(name: String, sizeDp: Int, onOpen: () -> Unit) {
    Column(Modifier.size(sizeDp.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.errorContainer)
        .clickable(onClickLabel = tr("اعرف السبب"), onClick = onOpen).padding(6.dp).testTag("eagle-broken-picture"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Default.BrokenImage, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
        Text(tr("تعذّر عرض الصورة"), color = MaterialTheme.colorScheme.onErrorContainer, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelSmall, maxLines = 3)
        if (sizeDp >= NAME_FITS) Text(name, color = MaterialTheme.colorScheme.onErrorContainer, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
    }
}

private const val NAME_FITS = 120
