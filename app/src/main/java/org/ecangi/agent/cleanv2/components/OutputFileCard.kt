package org.ecangi.agent.cleanv2.components

import android.widget.Toast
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
    /** The words for a kind: its name, or for one without a name the ending itself. */
    fun label(name: String): String = FileKind.of(name).label.ifEmpty { name.substringAfterLast('.', "File").uppercase() }

    /** A historic leaf alone is usable only when it identifies exactly one authored file. */
    fun candidates(filesDir: File, name: String): List<File> {
        val leaf = name.substringAfterLast('/')
        if (leaf.isBlank() || leaf == "." || leaf == ".." || '\\' in leaf || leaf.any(Char::isISOControl)) return emptyList()
        val dirs = when (name) {
            "created/$leaf" -> listOf(DocumentFiles.directory(filesDir))
            "agent_outputs/$leaf" -> listOf(File(filesDir, "agent_outputs"))
            leaf -> listOf(DocumentFiles.directory(filesDir), File(filesDir, "agent_outputs"))
            else -> return emptyList()
        }
        return dirs.map { File(it, leaf) }.filter { canExport(it, filesDir) && it.canonicalFile == File(it.parentFile!!.canonicalFile, leaf) }
    }

    fun locate(filesDir: File, name: String): File? = candidates(filesDir, name).singleOrNull()

    fun reference(filesDir: File, file: File): String? = file.takeIf { canExport(it, filesDir) }?.let {
        when (it.canonicalFile.parentFile) {
            DocumentFiles.directory(filesDir).canonicalFile -> "created/${it.name}"
            File(filesDir, "agent_outputs").canonicalFile -> "agent_outputs/${it.name}"
            else -> null
        }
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
    val title = name.substringAfterLast('/')
    val matches = OutputFiles.candidates(context.filesDir, name)
    val file = matches.singleOrNull()
    val origin = if (file != null && '/' in name && OutputFiles.candidates(context.filesDir, title).size > 1)
        " · " + if (name.startsWith("created/")) tr("المستندات") else tr("الملفات") else ""
    val toast: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    val export = rememberExport(context, toast)
    val outside: (File) -> Unit = { made ->
        runCatching { check(OutputFiles.locate(context.filesDir, name) == made); openOutput(context, made) }
            .onFailure { toast(tr("تعذّر فتح الملف")) }
    }
    var viewing by remember(name) { mutableStateOf(false) }
    if (viewing && file != null) fileViewer(file, onOutside = { outside(file) }) { viewing = false }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp, shadowElevation = 2.dp,
        modifier = modifier.widthIn(max = 340.dp).fillMaxWidth().padding(vertical = 6.dp).testTag("eagle-output-card")
            .pressable(enabled = file != null, label = tr("فتح الملف")) {
                file?.takeIf { OutputFiles.locate(context.filesDir, name) == it }
                    ?.let { if (FilePages.canShow(it.name)) viewing = true else outside(it) }
            }) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            fileCover(title, file, 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface)
                Text(if (matches.size > 1) tr("يوجد أكثر من ملف بهذا الاسم. اختر الملف من قائمة الملفات.")
                    else if (file == null) tr("الملف لم يعد موجوداً") else OutputFiles.label(title) + " · " + OutputFiles.size(file.length()) + origin,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (file != null) {
                PressIconButton(onClick = { runCatching {
                    check(OutputFiles.locate(context.filesDir, name) == file); shareOutput(context, file)
                }.onFailure { toast(tr("تعذّرت المشاركة")) } }) {
                    Icon(Icons.Default.Share, contentDescription = tr("مشاركة"), tint = MaterialTheme.colorScheme.primary)
                }
                PressIconButton(onClick = {
                    if (OutputFiles.locate(context.filesDir, name) == file) export(file) else toast(tr("تعذّر فتح الملف"))
                }) {
                    Icon(Icons.Default.Download, contentDescription = tr("حفظ في الهاتف"), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
