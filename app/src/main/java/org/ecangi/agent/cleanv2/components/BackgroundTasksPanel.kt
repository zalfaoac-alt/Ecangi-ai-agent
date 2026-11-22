package org.ecangi.agent.cleanv2.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.BackgroundTaskController
import org.ecangi.agent.iaaa.BackgroundTaskStore

/** Pure panel selectors are also unit tested; Compose renders only these task states. */
internal fun incompleteTasks(tasks: List<BackgroundTaskStore.Task>) = tasks.filter {
    it.state != BackgroundTaskStore.State.COMPLETED &&
        it.state != BackgroundTaskStore.State.CANCELLED
}
internal fun completedTasks(tasks: List<BackgroundTaskStore.Task>) = tasks.filter {
    it.state == BackgroundTaskStore.State.COMPLETED
}
internal fun approvedDeletionId(target: String?, confirmed: Boolean): String? =
    target?.takeIf { confirmed }
internal fun stopActiveTasks(
    controller: BackgroundTaskController, tasks: List<BackgroundTaskStore.Task>
): Int = tasks.filter {
    it.state == BackgroundTaskStore.State.RUNNING ||
        it.state == BackgroundTaskStore.State.QUEUED
}.count { controller.stop(it.id) }

/** UI ownership stays here so CleanChatScreen remains under 300 lines. */
@Composable
fun BackgroundTaskInputs(
    input: String,
    onInputChange: (String) -> Unit,
    busy: Boolean,
    onSend: () -> Unit,
    onNormalStop: () -> Unit,
    onAttach: () -> Unit,
    onVoice: () -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val controller = remember(app) { BackgroundTaskController(app) }
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf<List<BackgroundTaskStore.Task>>(emptyList()) }
    var panelOpen by remember { mutableStateOf(false) }
    val notificationPrefs = remember(app) {
        app.getSharedPreferences("ignacio_background_notification", 0)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun refresh() {
        scope.launch { tasks = withContext(Dispatchers.IO) { controller.all() } }
    }
    LaunchedEffect(controller) {
        tasks = withContext(Dispatchers.IO) { controller.recoverAbandoned(); controller.all() }
        if (incompleteTasks(tasks).isNotEmpty()) panelOpen = true
        while (isActive) {
            delay(1500)
            tasks = withContext(Dispatchers.IO) { controller.all() }
        }
    }
    fun create() {
        if (busy || input.isBlank()) return
        val instructions = try { BackgroundTaskStore.plan(input) }
            catch (e: IllegalArgumentException) { onError(e.message ?: "خطة غير صالحة"); return }
        if (Build.VERSION.SDK_INT >= 33 &&
            !notificationPrefs.getBoolean("asked", false)) {
            notificationPrefs.edit().putBoolean("asked", true).apply()
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { controller.create(instructions) }
                onInputChange("")
                panelOpen = true
                refresh()
            } catch (e: Exception) { onError("تعذّر إنشاء المهمة: ${e.message ?: e.javaClass.simpleName}") }
        }
    }
    val active = tasks.filter { it.state == BackgroundTaskStore.State.RUNNING ||
        it.state == BackgroundTaskStore.State.QUEUED }
    Column {
        TextButton(onClick = { panelOpen = true }) {
            Text("المهام الخلفية (${incompleteTasks(tasks).size})")
        }
        ChatInputBar(input, onInputChange, busy || active.isNotEmpty(),
            onSend = onSend,
            onStop = {
                onNormalStop()
                scope.launch {
                    withContext(Dispatchers.IO) {
                        stopActiveTasks(controller, active)
                    }
                    refresh()
                }
            },
            onAttach = onAttach, onVoice = onVoice,
            onBackgroundTask = { create() })
    }
    if (panelOpen) BackgroundTasksPanel(tasks,
        onClose = { panelOpen = false },
        onResume = { id -> scope.launch {
            withContext(Dispatchers.IO) { controller.resume(id) }; refresh()
        } },
        onStop = { id -> scope.launch {
            withContext(Dispatchers.IO) { controller.stop(id) }; refresh()
        } },
        onDelete = { id -> scope.launch {
            withContext(Dispatchers.IO) { controller.delete(id) }; refresh()
        } },
        onRefresh = { refresh() })
}

@Composable
fun BackgroundTasksPanel(
    tasks: List<BackgroundTaskStore.Task>, onClose: () -> Unit,
    onResume: (String) -> Unit, onStop: (String) -> Unit,
    onDelete: (String) -> Unit, onRefresh: () -> Unit
) {
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("المهام الخلفية") },
        text = {
            Column {
                if (tasks.isEmpty()) Text("لا توجد مهام محفوظة")
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(incompleteTasks(tasks), key = { it.id }) { task ->
                        Column(Modifier.padding(bottom = 12.dp)) {
                            Text(task.steps.firstOrNull()?.instruction.orEmpty(),
                                style = MaterialTheme.typography.titleSmall)
                            Text("${task.state.name} · الخطوة ${task.next + 1} من ${task.steps.size}")
                            task.errorCode?.let { Text("السبب: $it") }
                            Row {
                                if (task.state != BackgroundTaskStore.State.RUNNING)
                                    TextButton(onClick = { onResume(task.id) }) { Text("استئناف") }
                                if (task.state == BackgroundTaskStore.State.RUNNING ||
                                    task.state == BackgroundTaskStore.State.QUEUED)
                                    TextButton(onClick = { onStop(task.id) }) { Text("إيقاف") }
                                TextButton(onClick = { deleteTarget = task.id }) { Text("حذف") }
                            }
                        }
                    }
                    items(completedTasks(tasks), key = { it.id }) { task ->
                        Column(Modifier.padding(bottom = 12.dp)) {
                            Text("مكتملة · ${task.steps.size} خطوات",
                                style = MaterialTheme.typography.titleSmall)
                            task.steps.forEach { step ->
                                val lines = step.citations.map {
                                    AnswerSourceFlow.Line(it.text, AnswerSourceFlow.Status.SUPPORTED,
                                        it.sourceId, it.quote)
                                }
                                if (lines.isNotEmpty()) ChatMessageItem(
                                    ChatMessage("assistant", step.answer.orEmpty()),
                                    onSpeak = {}, sourceLines = lines)
                                if (step.discarded > 0) Text("حُذفت ${step.discarded} جمل غير موثّقة")
                            }
                            TextButton(onClick = { deleteTarget = task.id }) { Text("حذف") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("إغلاق") } },
        dismissButton = { TextButton(onClick = onRefresh) { Text("تحديث") } }
    )
    deleteTarget?.let { id ->
        AlertDialog(onDismissRequest = { deleteTarget = null },
            title = { Text("تأكيد حذف المهمة") },
            text = { Text("حذف المهمة ونتائجها المحفوظة؟") },
            confirmButton = { TextButton(onClick = {
                approvedDeletionId(deleteTarget, true)?.let(onDelete)
                deleteTarget = null
            }) { Text("حذف") } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("إلغاء") } })
    }
}
