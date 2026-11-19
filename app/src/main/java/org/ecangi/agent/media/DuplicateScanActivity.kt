package org.ecangi.agent.media

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.app.Activity
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import org.ecangi.agent.SovereignDatabase
import org.ecangi.agent.execution.UnifiedTaskEngine

/** Native MediaStore scan and Android-mediated batch trash / delete. */
class DuplicateScanActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { DuplicateScanPanel(this) }
    }
}

@Composable
private fun DuplicateScanPanel(activity: DuplicateScanActivity) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Grant photo access, then scan for exact duplicates.") }
    var report by remember { mutableStateOf<DuplicateReport?>(null) }
    var running by remember { mutableStateOf(false) }
    var processed by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var actionKind by remember { mutableStateOf("trash") }
    val androidMediaRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            status = "Android approved the $actionKind request. Rescanning to verify…"
            running = true
            scope.launch {
                try {
                    report = MediaDuplicateEngine(activity).scan()
                    status = "Rescan completed. Review remaining duplicates."
                } catch (e: Exception) {
                    status = "Rescan unavailable: ${e.javaClass.simpleName}. Changes not verified."
                } finally { running = false }
            }
        } else status = "Android did not authorize this media operation. No app deletion attempted."
    }
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE
    val requestPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        status = if (granted) "Photo access granted. Tap Scan."
            else "Permission denied. You can grant photo access in Android Settings."
    }
    var scanJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var backgroundJob by remember { mutableStateOf<String?>(null) }
    var backgroundStatus by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { scanJob?.cancel() } }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Exact duplicate images", style = MaterialTheme.typography.titleLarge)
        Text("Find byte-identical photos; optionally send a bounded batch to Android Trash " +
            "or permanently delete after Android's required permission dialog. " +
            "The first copy in each group is always retained. Partial photo access limits results.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { requestPermission.launch(permission) }) { Text("Grant photos") }
            Button(enabled = !running, onClick = {
                running = true
                report = null
                processed = 0
                total = 0
                scanJob = scope.launch {
                    try {
                        val result = MediaDuplicateEngine(activity).scan { done, count ->
                            processed = done
                            total = count
                        }
                        report = result
                        status = "Scan completed"
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        status = "Scan cancelled"
                        throw e
                    } catch (e: Exception) {
                        status = "Scan failed: ${e.javaClass.simpleName}"
                    } finally { running = false }
                }
            }) { Text("Scan") }
            if (running) {
                TextButton(onClick = { scanJob?.cancel() }) { Text("Cancel") }
            }
        }
        Button(onClick = {
            scope.launch {
                try {
                    val id = UnifiedTaskEngine.enqueue(activity, "scan duplicate images")
                    backgroundJob = id
                    backgroundStatus = "Background task queued: " + id.take(8)
                    SovereignDatabase.get(activity).unifiedTasks().observe(id).collect { task ->
                        if (task != null) {
                            backgroundStatus = "Background task: " + task.state +
                                if (task.result.isNotBlank()) "\n" + task.result.take(800) else ""
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) {
                    backgroundStatus = "Queue failed: " + e.javaClass.simpleName
                }
            }
        }, enabled = !running) { Text("Run background scan") }
        if (backgroundJob != null) {
            Text(backgroundStatus)
            if (backgroundStatus.contains("QUEUED") || backgroundStatus.contains("RUNNING")) {
                TextButton(onClick = {
                    backgroundJob?.let { taskId ->
                        scope.launch {
                            UnifiedTaskEngine.cancel(activity, taskId)
                            backgroundStatus = "Cancellation requested"
                        }
                    }
                }) { Text("Cancel background task") }
            }
        }
        Text(status)
        if (running) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text("Hashed $processed / $total candidate images")
        }
        report?.let { result ->
            Text("Indexed: ${result.indexed} | Hashed: ${result.hashed} | Unreadable: ${result.unreadable}")
            Text("Duplicate groups: ${result.groups.size} | Redundant files: ${result.duplicateFiles}")
            Text("Potential recoverable bytes: ${result.redundantBytes}")
            if (result.duplicateFiles > 0) {
                val redundant = result.groups.flatMap { group -> group.images.drop(1) }
                    .map { it.uri }.distinct().take(2000)
                Text("Selected for review: ${redundant.size} redundant photos. " +
                    "One identical copy of each group is excluded from deletion.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !running && Build.VERSION.SDK_INT >= 30,
                        onClick = {
                            try {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    actionKind = "trash"
                                    val pending = MediaStore.createTrashRequest(
                                        activity.contentResolver, redundant.toMutableList(), true)
                                    androidMediaRequest.launch(IntentSenderRequest.Builder(
                                        pending.intentSender).build())
                                } else {
                                    status = "Android 11 or later is needed to move other apps' photos to Trash."
                                }
                            } catch (e: Exception) {
                                status = "Unable to request Trash: ${e.javaClass.simpleName}"
                            }
                        }) { Text("Move to Trash") }
                    OutlinedButton(enabled = !running && Build.VERSION.SDK_INT >= 30,
                        onClick = {
                            try {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    actionKind = "permanent delete"
                                    val pending = MediaStore.createDeleteRequest(
                                        activity.contentResolver, redundant.toMutableList())
                                    androidMediaRequest.launch(IntentSenderRequest.Builder(
                                        pending.intentSender).build())
                                } else {
                                    status = "Android 11 or later is needed for batch photo deletion."
                                }
                            } catch (e: Exception) {
                                status = "Unable to request deletion: ${e.javaClass.simpleName}"
                            }
                        }) { Text("Delete permanently") }
                }
                if (result.duplicateFiles > redundant.size) {
                    Text("Only the first 2000 redundant images are included in this batch. " +
                        "Rescan and repeat after the system approves.")
                }
            }
            LazyColumn {
                items(result.groups) { group ->
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Text("${group.images.size} identical files — ${group.redundantBytes} redundant bytes")
                        Text("SHA-256: ${group.sha256}")
                        group.images.forEach { Text("${it.displayName} — ${it.bytes} bytes — ${it.uri}") }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
