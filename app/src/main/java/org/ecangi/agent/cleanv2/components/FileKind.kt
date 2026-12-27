package org.ecangi.agent.cleanv2.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.io.File
import org.ecangi.agent.cleanv2.AttachmentKinds
import org.ecangi.agent.cleanv2.AudioTranscriber
import org.ecangi.agent.cleanv2.FilePages
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.iaaa.tools.formats.TextFormatAdapter

/** PRV-01: every kind of file has its own colour and its own drawing, so he knows it before reading its name. */
internal enum class FileKind(val label: String, val color: Color) {
    PDF("PDF", color = Color(color = 0xFFDC2626)), WORD("Word", color = Color(color = 0xFF2563EB)), EXCEL("Excel", color = Color(color = 0xFF16A34A)),
    POWERPOINT("PowerPoint", color = Color(color = 0xFFEA580C)), TEXT("Text", color = Color(color = 0xFF0369A1)), PICTURE("Image", color = Color(color = 0xFF7C3AED)),
    AUDIO("Audio", color = Color(color = 0xFFBE185D)), ARCHIVE("ZIP", color = Color(color = 0xFF92400E)), CODE("Code", color = Color(color = 0xFF334155)),
    OTHER("", color = Color(color = 0xFF0369A1));

    val icon: ImageVector get() = when (this) {
        PDF -> Icons.Default.PictureAsPdf
        WORD -> Icons.Default.Description
        TEXT -> Icons.AutoMirrored.Filled.Notes
        EXCEL -> Icons.Default.TableChart
        POWERPOINT -> Icons.Default.Slideshow
        PICTURE -> Icons.Default.Image
        AUDIO -> Icons.Default.Audiotrack
        ARCHIVE -> Icons.Default.FolderZip
        CODE -> Icons.Default.Code
        OTHER -> Icons.Default.InsertDriveFile
    }

    companion object {
        private val WORDS = setOf("txt", "md", "markdown", "log")

        fun of(name: String): FileKind = when (val ending = AttachmentKinds.ending(name)) {
            "pdf" -> PDF
            "doc", "docx" -> WORD
            "xls", "xlsx", "csv", "tsv" -> EXCEL
            "ppt", "pptx" -> POWERPOINT
            "zip" -> ARCHIVE
            in AttachmentKinds.PICTURES -> PICTURE
            in WORDS -> TEXT
            in TextFormatAdapter.EXTENSIONS -> CODE
            else -> if (AudioTranscriber.isAudio(name)) AUDIO else OTHER
        }
    }
}

/** The first page of a PDF or the picture itself, small; the drawing of its kind for every other file. */
@Composable
internal fun fileCover(name: String, file: File?, size: Dp) {
    val kind = FileKind.of(name)
    var cover by remember(name, file) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(name, file) {
        cover = file?.let { offMain { FilePages.cover(it, COVER_PX) } }
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(12.dp)).background(if (cover == null) kind.color else Color.White),
        contentAlignment = Alignment.Center) {
        val shown = cover
        if (shown == null) Icon(kind.icon, contentDescription = kind.label, tint = Color.White)
        else Image(shown.asImageBitmap(), contentDescription = kind.label, Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
    }
}

private const val COVER_PX = 200
