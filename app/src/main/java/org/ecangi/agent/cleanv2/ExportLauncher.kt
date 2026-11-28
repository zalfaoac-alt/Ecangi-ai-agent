package org.ecangi.agent.cleanv2

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import org.ecangi.agent.iaaa.documents.DocumentFiles
import org.ecangi.agent.iaaa.documents.DocumentFormat
import java.io.File

/** Keep recent outputs in chat and let the owner find and open older authored documents. */
@Composable
fun OutputFilesRow(context: Context, export: (File) -> Unit, onError: (String) -> Unit) {
    var showDocuments by remember { mutableStateOf(false) }
    val authored = DocumentFiles.directory(context.filesDir).listFiles().orEmpty()
        .filter { canExport(it, context.filesDir) }.sortedByDescending { it.lastModified() }
    val previous = File(context.filesDir, "agent_outputs").listFiles().orEmpty()
        .filter { it.extension in setOf("txt", "pdf") && canExport(it, context.filesDir) }
    (authored + previous).sortedByDescending { it.lastModified() }.take(2)
        .forEach { OutputFileRow(context, it, export, onError) }
    if (authored.isNotEmpty()) TextButton(onClick = { showDocuments = true }) { Text("كل المستندات") }
    if (showDocuments) AlertDialog(onDismissRequest = { showDocuments = false },
        title = { Text("المستندات") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                authored.forEach { OutputFileRow(context, it, export, onError) }
            }
        },
        confirmButton = { TextButton(onClick = { showDocuments = false }) { Text("إغلاق") } })
}

@Composable
private fun OutputFileRow(context: Context, file: File, export: (File) -> Unit, onError: (String) -> Unit) {
    Column(Modifier.padding(start = 12.dp)) {
        Text(file.name, maxLines = 1)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { runCatching { openOutput(context, file) }.onFailure { onError("تعذّر فتح المستند") } }) { Text("فتح / Open") }
            TextButton(onClick = { export(file) }) { Text("حفظ / Export") }
            TextButton(onClick = { runCatching { shareOutput(context, file) }.onFailure { onError("تعذّرت المشاركة") } }) { Text("مشاركة / Share") }
        }
    }
}

/** Only authored outputs may receive an external URI, never the imported documents. */
internal fun canExport(source: File?, filesDir: File): Boolean {
    if (source == null || !source.isFile) return false
    return when (source.canonicalFile.parentFile) {
        File(filesDir, "agent_outputs").canonicalFile -> true
        DocumentFiles.directory(filesDir).canonicalFile -> DocumentFormat.from(source.extension) != null
        else -> false
    }
}

internal fun outputMime(file: File): String = DocumentFormat.from(file.extension)?.mime ?: "text/plain"

private fun outputUri(context: Context, file: File): Uri {
    require(canExport(file, context.filesDir))
    return FileProvider.getUriForFile(context, context.packageName + ".files", file)
}

private fun openOutput(context: Context, file: File) {
    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(outputUri(context, file), outputMime(file))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Share an agent output (a CV PDF, a letter) to WhatsApp, e-mail or Drive through Android's share sheet. */
fun shareOutput(context: Context, file: File) {
    val uri = outputUri(context, file)
    val send = Intent(Intent.ACTION_SEND).setType(outputMime(file))
        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, file.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** "Export <file>": the phone's save dialog, then a copy of the file to where the owner chose. */
@Composable
fun rememberExport(context: Context, onResult: (String) -> Unit): (File) -> Unit {
    var pending by remember { mutableStateOf<File?>(null) }
    val save: (android.net.Uri?) -> Unit = save@{ uri ->
        val source = pending
        pending = null
        if (uri == null) return@save
        onResult(try {
            check(canExport(source, context.filesDir)) { "not an agent output" }
            context.contentResolver.openOutputStream(uri)?.use { out -> source!!.inputStream().use { it.copyTo(out) } }
                ?: error("cannot write")
            "Exported " + source!!.name
        } catch (e: Exception) { "Export failed: " + e.javaClass.simpleName })
    }
    val contract = remember { object : ActivityResultContract<File, Uri?>() {
        override fun createIntent(context: Context, input: File): Intent =
            ActivityResultContracts.CreateDocument(outputMime(input)).createIntent(context, input.name)

        override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
            if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
    } }
    val launcher = rememberLauncherForActivityResult(contract, save)
    return { file -> pending = file; launcher.launch(file) }
}
