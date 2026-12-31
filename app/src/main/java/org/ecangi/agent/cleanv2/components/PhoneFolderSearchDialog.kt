package org.ecangi.agent.cleanv2.components

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.IOException
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.documents.PhoneFolderSearch
import org.ecangi.agent.iaaa.documents.PhoneFolderSource

internal fun canSearchPhoneFolder(selected: Boolean, query: String, scanning: Boolean) =
    selected && query.trim().length in 1..4096 && !scanning

private data class FolderScan(val tree: Uri, val query: String, val offset: Int = 0)

@Composable
internal fun PhoneFolderSearchDialog(initialFolder: Uri? = null, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val source = remember(context) { PhoneFolderSource(context.contentResolver) }
    // Deliberately not saveable: no paths, query or results go to state persistence or chat history.
    var tree by remember { mutableStateOf<Uri?>(null) }
    var query by remember { mutableStateOf("") }
    var request by remember { mutableStateOf<FolderScan?>(null) }
    var page by remember { mutableStateOf<PhoneFolderSearch.Result?>(null) }
    var issue by remember { mutableStateOf<Int?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { response ->
        if (response.resultCode == Activity.RESULT_OK) {
            val data = response.data
            val uri = data?.data
            val readable = ((data?.flags ?: 0) and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0
            tree = uri?.takeIf {
                readable && PhoneFolderSource.accepts(it.scheme, it.authority, android.provider.DocumentsContract.isTreeUri(it))
            }
            page = null
            issue = if (tree == null) R.string.phone_folder_not_local else null
        }
    }

    LaunchedEffect(request) {
        val scan = request ?: return@LaunchedEffect
        issue = null
        try {
            page = source.search(scan.tree, scan.query, scan.offset)
        } catch (_: SecurityException) {
            issue = R.string.phone_folder_unavailable
        } catch (_: IllegalArgumentException) {
            issue = R.string.phone_folder_unavailable
        } catch (_: IOException) {
            issue = R.string.phone_folder_unavailable
        }
        request = null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.phone_folder_title)) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.phone_folder_privacy))
                TextButton(enabled = request == null, modifier = Modifier.why(WhyNot.working(request != null)), onClick = {
                    try {
                        picker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            .putExtra(Intent.EXTRA_LOCAL_ONLY, true).apply {
                                initialFolder?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
                            })
                    } catch (_: android.content.ActivityNotFoundException) {
                        issue = R.string.phone_folder_unavailable
                    } catch (_: SecurityException) {
                        issue = R.string.phone_folder_unavailable
                    }
                }) { Text(stringResource(if (tree == null) R.string.phone_folder_choose else R.string.phone_folder_change)) }
                OutlinedTextField(value = query, enabled = request == null,
                    onValueChange = { query = it; page = null; issue = null },
                    singleLine = true, label = { Text(stringResource(R.string.phone_folder_query)) })
                issue?.let { Text(stringResource(it)) }
                if (request != null) Text(stringResource(R.string.phone_folder_running))
                page?.takeIf { request == null }?.let { result ->
                    Text(stringResource(R.string.phone_folder_totals, result.totalMatches, result.filesExamined))
                    if (result.filesNotRead != 0 || result.foldersNotRead != 0)
                        Text(stringResource(R.string.phone_folder_partial, result.filesNotRead, result.foldersNotRead))
                    result.matches.forEach { Text(it) }
                    result.nextOffset?.let { next ->
                        TextButton(onClick = { tree?.let { request = FolderScan(it, query, next) } }) {
                            Text(stringResource(R.string.phone_folder_next))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = canSearchPhoneFolder(tree != null, query, request != null),
            modifier = Modifier.why(WhyNot.first(
                (request != null) to WhyNot.WORKING,
                (tree == null) to org.ecangi.agent.cleanv2.tr("اختر مجلداً أولاً."),
                (query.trim().isEmpty()) to org.ecangi.agent.cleanv2.tr("اكتب ما تبحث عنه."))),
            onClick = { tree?.let { page = null; request = FolderScan(it, query) } }) {
            Text(stringResource(R.string.phone_folder_search))
        } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.phone_folder_close)) } }
    )
}
