package org.ecangi.agent.cleanv2

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

object FilePickerHelper {
    /** Validate an untrusted provider filename before using it in the private documents directory. */
    internal fun safeFileName(name: String?): String? {
        val candidate = name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (candidate.length > 128 || candidate == "." || candidate.contains("..") ||
            candidate.any { it == '/' || it == '\\' || it.code < 32 }) return null
        return candidate
    }

    /** Copies a URI to the private documents folder; never overwrites an existing file. */
    fun copyUriToDocuments(context: Context, uri: Uri): String? {
        val name = safeFileName(getFileName(context, uri)) ?: return null
        val docsDir = File(context.filesDir, "documents").canonicalFile
        if (!docsDir.isDirectory && !docsDir.mkdirs()) return null
        val destination = File(docsDir, name).canonicalFile
        if (destination.parentFile != docsDir || destination.exists()) return null
        val input = try { context.contentResolver.openInputStream(uri) } catch (_: Exception) { null }
            ?: return null
        var created = false
        return try {
            input.use { stream ->
                if (!destination.createNewFile()) return null
                created = true
                destination.outputStream().use { output ->
                    val bytes = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val count = stream.read(bytes)
                        if (count < 0) break
                        total += count
                        require(total <= 20L * 1024 * 1024) { "File exceeds 20 MB" }
                        output.write(bytes, 0, count)
                    }
                }
            }
            name
        } catch (_: Exception) {
            if (created) destination.delete()
            null
        }
    }

    private fun getFileName(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) null
            else {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            }
        }
    } catch (_: Exception) { null }
}

/** The launcher is kept outside CleanChatScreen to respect the 300-line quality gate. */
@Composable
fun FileAttachButton(onImported: (String?) -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val name = withContext(Dispatchers.IO) { FilePickerHelper.copyUriToDocuments(context, uri) }
            onImported(name)
        }
    }
    IconButton(onClick = { launcher.launch("*/*") }) {
        Icon(Icons.Default.AttachFile, contentDescription = "Attach File")
    }
}
