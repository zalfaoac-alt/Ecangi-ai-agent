package org.ecangi.agent.media

import android.Manifest
import android.os.Build
import android.os.Bundle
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
import androidx.work.WorkInfo
import androidx.work.WorkManager
import org.ecangi.agent.execution.TaskExecutionEngine
import org.ecangi.agent.execution.TaskExecutionWorker

/** Native MediaStore scanning screen. Does not delete or mutate user content. */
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
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE
    val requestPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        status = if (granted) "Photo access granted. Tap Scan."
            else "Permission denied. You can grant photo access in Android Settings."
    }
    var scanJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var backgroundJob by remember { mutableStateOf<java.util.UUID?>(null) }
    var backgroundStatus by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { scanJob?.cancel() } }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Exact duplicate images", style = MaterialTheme.typography.titleLarge)
        Text("Read-only MediaStore scan. No automatic deletion. Partial photo access limits results.")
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
            val id = TaskExecutionEngine(activity).enqueue("scan duplicate images")
            if (id == null) {
                backgroundStatus = "Command not supported"
            } else {
                backgroundJob = id
                backgroundStatus = "Background scan queued: $id"
                scope.launch {
                    WorkManager.getInstance(activity).getWorkInfoByIdFlow(id).collect { info ->
                        if (info != null) {
                            backgroundStatus = when (info.state) {
                                WorkInfo.State.SUCCEEDED -> {
                                    val data = info.outputData
                                    "Background scan finished: indexed ${data.getInt(TaskExecutionWorker.KEY_INDEXED, 0)}, " +
                                    "duplicates ${data.getInt(TaskExecutionWorker.KEY_DUPLICATES, 0)}, " +
                                    "redundant bytes ${data.getLong(TaskExecutionWorker.KEY_REDUNDANT_BYTES, 0)}"
                                }
                                WorkInfo.State.FAILED -> "Background scan failed: ${info.outputData.getString(TaskExecutionWorker.KEY_ERROR)}"
                                else -> "Background scan: ${info.state}"
                            }
                        }
                    }
                }
            }
        }, enabled = !running) { Text("Run background scan") }
        if (backgroundJob != null) {
            Text(backgroundStatus)
            TextButton(onClick = {
                backgroundJob?.let { TaskExecutionEngine(activity).cancel(it) }
                backgroundStatus = "Cancellation requested"
            }) { Text("Cancel background task") }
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
