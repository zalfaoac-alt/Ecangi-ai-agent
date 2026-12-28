package org.ecangi.agent.cleanv2

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.ecangi.agent.iaaa.documents.DocumentFiles
import org.ecangi.agent.iaaa.documents.DocumentFormat
import org.ecangi.agent.iaaa.documents.PictureCopy
import java.io.File

/** The side-menu archive: every file Eagle made, newest first, each as the same card the chat shows. */
@Composable
fun OutputFilesRow(context: Context, export: (File) -> Unit, onError: (String) -> Unit) {
    var showDocuments by remember { mutableStateOf(false) }
    val files = (DocumentFiles.directory(context.filesDir).listFiles().orEmpty().toList() +
        File(context.filesDir, "agent_outputs").listFiles().orEmpty())
        .filter { canExport(it, context.filesDir) }.sortedByDescending { it.lastModified() }
    files.take(3).forEach { file -> org.ecangi.agent.cleanv2.components.OutputFiles.reference(context.filesDir, file)?.let {
        org.ecangi.agent.cleanv2.components.OutputFileCard(it) } }
    if (files.size > 3) TextButton(onClick = { showDocuments = true }) { Text(tr("كل الملفات (%s)", files.size)) }
    if (showDocuments) AlertDialog(onDismissRequest = { showDocuments = false },
        title = { Text(tr("الملفات")) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                files.forEach { file -> org.ecangi.agent.cleanv2.components.OutputFiles.reference(context.filesDir, file)?.let {
                    org.ecangi.agent.cleanv2.components.OutputFileCard(it) } }
            }
        },
        confirmButton = { TextButton(onClick = { showDocuments = false }) { Text(tr("إغلاق")) } })
}

/** Only authored outputs may receive an external URI, never the imported documents. */
internal fun canExport(source: File?, filesDir: File): Boolean {
    if (source == null || !source.isFile || source.name.startsWith(".")) return false   // a dot: not finished yet
    val root = filesDir.canonicalFile
    val canonical = source.canonicalFile
    val lexicalParent = source.absoluteFile.toPath().normalize().parent?.toFile() ?: return false
    val lexicalRoot = filesDir.absoluteFile.toPath().normalize().toFile()
    val expected = when (lexicalParent) {
        File(lexicalRoot, "agent_outputs"), File(root, "agent_outputs") -> File(root, "agent_outputs")
        DocumentFiles.directory(lexicalRoot), DocumentFiles.directory(root) -> DocumentFiles.directory(root)
        else -> return false
    }
    if (canonical != File(expected, source.name)) return false
    return when (expected) {
        File(root, "agent_outputs") -> true
        DocumentFiles.directory(root) -> DocumentFormat.from(source.extension) != null ||
            AttachmentKinds.ending(source.name) in PictureCopy.ENDINGS
        else -> false
    }
}

internal fun outputMime(file: File): String = DocumentFormat.from(file.extension)?.mime ?: when (AttachmentKinds.ending(file.name)) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    else -> "text/plain"
}

private fun outputUri(context: Context, file: File): Uri {
    require(canExport(file, context.filesDir))
    return FileProvider.getUriForFile(context, context.packageName + ".files", file)
}

internal fun openOutput(context: Context, file: File) {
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

private fun copyOutput(context: Context, source: File?, to: Uri) {
    check(canExport(source, context.filesDir)) { "not an agent output" }
    context.contentResolver.openOutputStream(to)?.use { out -> source!!.inputStream().use { it.copyTo(out) } }
        ?: error("cannot write")
}

/** "Export <file>": the phone's save dialog, then a copy of the file to where the owner chose. */
@Composable
fun rememberExport(context: Context, onResult: (String) -> Unit): (File) -> Unit {
    // Saved with the screen: Android may close Eagle while its save window is open, and the file must still be known
    // after.
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberMainScope()
    val save: (android.net.Uri?) -> Unit = save@{ uri ->
        val source = pending?.let(::File)
        pending = null
        if (uri == null) return@save
        scope.launch {
            onResult(try {
                offMain { copyOutput(context, source, uri) }
                tr("حُفظ الملف: %s", source!!.name)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { tr("تعذّر حفظ الملف (%s)", e.javaClass.simpleName) })
        }
    }
    val contract = remember { object : ActivityResultContract<File, Uri?>() {
        override fun createIntent(context: Context, input: File): Intent =
            ActivityResultContracts.CreateDocument(outputMime(input)).createIntent(context, input.name)

        override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
            if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
    } }
    val launcher = rememberLauncherForActivityResult(contract, save)
    return { file -> pending = file.path; launcher.launch(file) }
}
