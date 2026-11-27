package org.ecangi.agent.cleanv2

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File

/** The two newest files Eagle wrote (a CV PDF, a letter), each with Export and Share. */
@Composable
fun OutputFilesRow(context: Context, export: (File) -> Unit, onError: (String) -> Unit) {
    File(context.filesDir, "agent_outputs").listFiles()
        ?.filter { it.isFile && (it.extension == "txt" || it.extension == "pdf") }
        ?.sortedByDescending { it.lastModified() }?.take(2)
        ?.forEach { file -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(file.name, Modifier.weight(1f).padding(start = 12.dp), maxLines = 1)
            TextButton(onClick = { export(file) }) { Text("حفظ / Export") }
            TextButton(onClick = { runCatching { shareOutput(context, file) }.onFailure { onError("Share failed") } }) { Text("مشاركة / Share") }
        } }
}

/** Only a file the agent wrote into its outputs folder may be exported to the phone's storage. */
internal fun canExport(source: File?, filesDir: File): Boolean {
    if (source == null || !source.isFile) return false
    return source.canonicalFile.parentFile == File(filesDir, "agent_outputs").canonicalFile
}

/** Share an agent output (a CV PDF, a letter) to WhatsApp, e-mail or Drive through Android's share sheet. */
fun shareOutput(context: Context, file: File) {
    val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
        .setType(if (file.extension == "pdf") "application/pdf" else "text/plain")
        .putExtra(android.content.Intent.EXTRA_STREAM, uri)
        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(android.content.Intent.createChooser(send, file.name).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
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
    // One save dialog per type, so the phone keeps the right extension (.pdf / .txt).
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf"), save)
    val text = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain"), save)
    return { file -> pending = file; (if (file.extension == "pdf") pdf else text).launch(file.name) }
}
