package org.ecangi.agent.media

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Owner reviews exact images and videos before one Android system batch consent. */
class MediaReviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MediaReviewPanel(this) }
    }
}

@Composable
private fun MediaReviewPanel(activity: MediaReviewActivity) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<MediaInventoryItem>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    var status by remember { mutableStateOf("Grant Android photo/video access, then inspect.") }
    var busy by remember { mutableStateOf(false) }
    fun scan() {
        scope.launch {
            busy = true
            try {
                items = MediaInventoryEngine(activity).largeMedia(150)
                selected = emptySet()
                status = "Loaded " + items.size + " largest accessible media files. " +
                    "Review exact selections. File size is not a duplicate test."
            } catch (e: Exception) {
                status = "Media access unavailable: " + e.javaClass.simpleName
            } finally { busy = false }
        }
    }
    val permissions = if (Build.VERSION.SDK_INT >= 33) {
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    } else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    val grant = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()) { _ -> scan() }
    val consent = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()) { response ->
        status = if (response.resultCode == Activity.RESULT_OK)
            "Android accepted the batch operation. Rescanning for verification."
        else "No Android batch authorization granted."
        if (response.resultCode == Activity.RESULT_OK) scan()
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Media storage review", style = MaterialTheme.typography.titleLarge)
        Text("Lists photos and videos visible to this app, largest first. " +
            "Only checked items are sent to Android's single Trash/Delete approval.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, onClick = { grant.launch(permissions) }) {
                Text("Grant / rescan")
            }
            OutlinedButton(enabled = !busy && items.isNotEmpty(), onClick = {
                selected = items.filter { it.bytes >= 50L * 1024 * 1024 }
                    .map { it.uri }.toSet()
            }) { Text("Select ≥50 MB") }
            TextButton(onClick = { selected = emptySet() }) { Text("Clear") }
        }
        Text(status)
        Text("Selected: " + selected.size + " files; " +
            selected.let { chosen -> items.filter { it.uri in chosen }.sumOf { it.bytes } / 1_048_576L } +
            " MiB")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy && selected.isNotEmpty() && Build.VERSION.SDK_INT >= 30,
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        try {
                            val request = MediaStore.createTrashRequest(activity.contentResolver,
                                selected.toList(), true)
                            consent.launch(IntentSenderRequest.Builder(request.intentSender).build())
                        } catch (e: Exception) {
                            status = "Trash request failed: " + e.javaClass.simpleName
                        }
                    }
                }) { Text("Trash selected") }
            OutlinedButton(enabled = !busy && selected.isNotEmpty() && Build.VERSION.SDK_INT >= 30,
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        try {
                            val request = MediaStore.createDeleteRequest(activity.contentResolver,
                                selected.toList())
                            consent.launch(IntentSenderRequest.Builder(request.intentSender).build())
                        } catch (e: Exception) {
                            status = "Delete request failed: " + e.javaClass.simpleName
                        }
                    }
                }) { Text("Delete selected") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(items, key = { it.uri.toString() }) { file ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = file.uri in selected,
                        onCheckedChange = { checked ->
                            selected = if (checked) selected + file.uri else selected - file.uri
                        })
                    Column(Modifier.weight(1f)) {
                        Text(file.name.take(80), style = MaterialTheme.typography.bodyMedium)
                        Text(file.kind + " • " + (file.bytes / 1_048_576L) +
                            " MiB", style = MaterialTheme.typography.labelSmall)
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
