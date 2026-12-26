package org.ecangi.agent.cleanv2.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import org.ecangi.agent.cleanv2.FilePages
import org.ecangi.agent.cleanv2.canExport
import org.ecangi.agent.cleanv2.openOutput
import org.ecangi.agent.cleanv2.rememberExport
import org.ecangi.agent.cleanv2.shareOutput
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.documents.DocumentFiles

/** Owner's choice (Dec 10 2026): a file Eagle made appears as a card inside the reply that made it, like ChatGPT. */
internal object OutputFiles {
    data class Kind(val label: String, val color: Color)

    /** Pure: the badge for a file type (PDF red, Word blue, Excel green, PowerPoint orange, other sky blue). */
    fun kind(name: String): Kind = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> Kind("PDF", Color(0xFFDC2626))
        "doc", "docx" -> Kind("Word", Color(0xFF2563EB))
        "xls", "xlsx", "csv" -> Kind("Excel", Color(0xFF16A34A))
        "ppt", "pptx" -> Kind("PowerPoint", Color(0xFFEA580C))
        "txt", "md" -> Kind("Text", Color(0xFF0369A1))
        else -> Kind(name.substringAfterLast('.', "File").uppercase(), Color(0xFF0369A1))
    }

    /** Pure: where an authored file with this name lives (the documents folder first, then older outputs). */
    fun locate(filesDir: File, name: String): File? {
        val safe = File(name).name.takeIf { it == name && it.isNotBlank() } ?: return null
        return listOf(File(DocumentFiles.directory(filesDir), safe), File(File(filesDir, "agent_outputs"), safe))
            .firstOrNull { canExport(it, filesDir) }
    }

    /** Pure: a readable size, «12 KB», «1.4 MB». */
    fun size(bytes: Long): String = when {
        bytes >= 1_048_576 -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1_048_576.0)
        bytes >= 1024 -> "${bytes / 1024} KB"
        else -> "$bytes B"
    }
}

@Composable
fun OutputFileCard(name: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val file = remember(name) { OutputFiles.locate(context.filesDir, name) }
    val kind = OutputFiles.kind(name)
    val toast: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    val export = rememberExport(context, toast)
    val outside: (File) -> Unit = { made ->
        runCatching { openOutput(context, made) }.onFailure { toast(tr("تعذّر فتح الملف")) }
    }
    var viewing by remember(name) { mutableStateOf(false) }
    if (viewing && file != null) fileViewer(file, onOutside = { outside(file) }) { viewing = false }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp, shadowElevation = 2.dp,
        modifier = modifier.widthIn(max = 340.dp).fillMaxWidth().padding(vertical = 6.dp).testTag("eagle-output-card")
            .pressable(enabled = file != null) {
                file?.let { if (FilePages.canShow(it.name)) viewing = true else outside(it) }
            }) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(kind.color), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Description, contentDescription = null, tint = Color.White)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface)
                Text(if (file == null) tr("الملف لم يعد موجوداً") else kind.label + " · " + OutputFiles.size(file.length()),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (file != null) {
                PressIconButton(onClick = { runCatching { shareOutput(context, file) }.onFailure { toast(tr("تعذّرت المشاركة")) } }) {
                    Icon(Icons.Default.Share, contentDescription = tr("مشاركة"), tint = MaterialTheme.colorScheme.primary)
                }
                PressIconButton(onClick = { export(file) }) {
                    Icon(Icons.Default.Download, contentDescription = tr("حفظ في الهاتف"), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
