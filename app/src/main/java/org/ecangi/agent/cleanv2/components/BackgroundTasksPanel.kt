package org.ecangi.agent.cleanv2.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.ecangi.agent.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
internal fun cancelledTasks(tasks: List<BackgroundTaskStore.Task>) = tasks.filter {
    it.state == BackgroundTaskStore.State.CANCELLED
}
internal fun taskTitle(task: BackgroundTaskStore.Task): String =
    task.steps.firstOrNull()?.instruction.orEmpty()
internal fun checkpointShowsChatTimestamp() = false
internal fun approvedDeletionId(target: String?, confirmed: Boolean): String? =
    target?.takeIf { confirmed }
/** Input busy state belongs exclusively to normal conversation, never WorkManager. */
internal fun conversationBusy(normalBusy: Boolean, @Suppress("UNUSED_PARAMETER")
    backgroundTasks: List<BackgroundTaskStore.Task>) = normalBusy
/** A normal chat Stop must not call BackgroundTaskController.stop(). */
internal fun stopNormalConversation(onNormalStop: () -> Unit) = onNormalStop()
internal fun stopFeedback(wasStopped: Boolean): String? =
    if (wasStopped) "تم إيقاف المهمة" else null
internal fun completedAtLabel(completedAt: Long?): String? = completedAt?.let {
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(it))
}

/** UI ownership stays here so CleanChatScreen remains under 300 lines. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackgroundTaskInputs(
    input: String,
    onInputChange: (String) -> Unit,
    busy: Boolean,
    onSend: () -> Unit,
    onNormalStop: () -> Unit,
    onAttach: () -> Unit,
    onVoice: () -> Unit,
    onError: (String) -> Unit,
    auxiliaryBusy: Boolean = false,
    listening: Boolean = false,
    attachment: String? = null,
    onRemoveAttachment: () -> Unit = {},
    onTalk: (() -> Unit)? = null,
    talking: Boolean = false,
    taskAccessory: @Composable () -> Unit = {},
    approvalDialogOpen: Boolean = false, showLongTaskEntry: Boolean = true, allowTaskPersistence: Boolean,
    outputMuted: Boolean = false, onMute: (() -> Unit)? = null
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
    var longTasksOpen by remember(approvalDialogOpen) { mutableStateOf(false) }
    fun create() {
        if (!allowTaskPersistence || busy || input.isBlank()) return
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
                withContext(Dispatchers.IO) { controller.createFromChat(instructions, allowTaskPersistence) } ?: return@launch
                onInputChange("")
                panelOpen = true
                refresh()
            } catch (e: Exception) { onError("تعذّر إنشاء المهمة: ${e.message ?: e.javaClass.simpleName}") }
        }
    }
    Column {
        FlowRow {
            if (onMute == null || onTalk == null) TextButton(onClick = { panelOpen = true }) {
                Text(stringResource(R.string.eagle_chat_background_count, incompleteTasks(tasks).size))
            }
            if (showLongTaskEntry) LongTaskStatusButton(enabled = !approvalDialogOpen, onClick = { longTasksOpen = true })
            taskAccessory()
        }
        ChatInputBar(input, onInputChange, conversationBusy(busy, tasks) || auxiliaryBusy,
            onSend = onSend, onStop = { stopNormalConversation(onNormalStop) },
            onAttach = onAttach, onVoice = onVoice,
            onBackgroundTask = if (allowTaskPersistence) ({ create() }) else null, listening = listening, attachment = attachment, onRemoveAttachment = onRemoveAttachment,
            onTalk = onTalk, talking = talking,
            dock = onMute?.let { ComposerDockActions(outputMuted, it, approvalDialogOpen, incompleteTasks(tasks).size) { panelOpen = true } })
    }
    if (longTasksOpen) LongTasksDialog(onClose = { longTasksOpen = false })
    if (panelOpen) BackgroundTasksPanel(tasks,
        onClose = { panelOpen = false },
        onResume = { id -> scope.launch {
            withContext(Dispatchers.IO) { controller.resume(id) }; refresh()
        } },
        onStop = { id ->
            val stopped = withContext(Dispatchers.IO) { controller.stop(id) }
            refresh()
            stopped
        },
        onDelete = { id -> scope.launch {
            withContext(Dispatchers.IO) { controller.delete(id) }; refresh()
        } },
        onRefresh = { refresh() })
}

@Composable
fun BackgroundTasksPanel(
    tasks: List<BackgroundTaskStore.Task>, onClose: () -> Unit,
    onResume: (String) -> Unit, onStop: suspend (String) -> Boolean,
    onDelete: (String) -> Unit, onRefresh: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var stopMessage by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.eagle_chat_background_title)) },
        text = {
            Column {
                if (stopMessage != null) Text(stopMessage!!, color = MaterialTheme.colorScheme.primary)
                if (tasks.isEmpty()) Text("لا توجد مهام محفوظة")
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    if (incompleteTasks(tasks).isNotEmpty()) item {
                        Text("المهام غير المكتملة", style = MaterialTheme.typography.titleMedium)
                    }
                    items(incompleteTasks(tasks), key = { it.id }) { task ->
                        Column(Modifier.padding(bottom = 12.dp)) {
                            Text(taskTitle(task), style = MaterialTheme.typography.titleSmall)
                            Text("${task.state.name} · الخطوة ${task.next + 1} من ${task.steps.size}")
                            task.errorCode?.let { Text("السبب: $it") }
                            Row {
                                if (task.state != BackgroundTaskStore.State.RUNNING)
                                    TextButton(onClick = { onResume(task.id) }) { Text("استئناف") }
                                if (task.state == BackgroundTaskStore.State.RUNNING ||
                                    task.state == BackgroundTaskStore.State.QUEUED)
                                    TextButton(onClick = {
                                        scope.launch {
                                            stopMessage = stopFeedback(onStop(task.id))
                                            onRefresh()
                                        }
                                    }) { Text("إيقاف") }
                                TextButton(onClick = { deleteTarget = task.id }) { Text("حذف") }
                            }
                        }
                    }
                    if (cancelledTasks(tasks).isNotEmpty()) item {
                        Text("المهام الموقوفة", style = MaterialTheme.typography.titleMedium)
                    }
                    items(cancelledTasks(tasks), key = { it.id }) { task ->
                        Column(Modifier.padding(bottom = 12.dp)) {
                            Text(taskTitle(task), style = MaterialTheme.typography.titleSmall)
                            Text("أُوقفت · ${task.next} من ${task.steps.size} خطوات",
                                style = MaterialTheme.typography.titleSmall)
                            StepCheckpoints(task)
                            TextButton(onClick = { deleteTarget = task.id }) { Text("حذف") }
                        }
                    }
                    if (completedTasks(tasks).isNotEmpty()) item {
                        Text("المهام المكتملة", style = MaterialTheme.typography.titleMedium)
                    }
                    items(completedTasks(tasks), key = { it.id }) { task ->
                        Column(Modifier.padding(bottom = 12.dp)) {
                            Text(taskTitle(task), style = MaterialTheme.typography.titleSmall)
                            Text("مكتملة · ${task.steps.size} خطوات",
                                style = MaterialTheme.typography.titleSmall)
                            StepCheckpoints(task)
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

/** Display only completed checkpoint results, including those retained after Stop. */
@Composable
private fun StepCheckpoints(task: BackgroundTaskStore.Task) {
    task.steps.filter { it.state == BackgroundTaskStore.StepState.COMPLETED }.forEach { step ->
        Text(step.instruction, style = MaterialTheme.typography.titleSmall)
        completedAtLabel(step.completedAt)?.let { Text("اكتملت: $it") }
        val lines = step.citations.map {
            AnswerSourceFlow.Line(it.text, AnswerSourceFlow.Status.SUPPORTED, it.sourceId, it.quote)
        }
        if (lines.isNotEmpty()) ChatMessageItem(
            ChatMessage("assistant", step.answer.orEmpty()),
            onSpeak = {}, sourceLines = lines, showTimestamp = checkpointShowsChatTimestamp()
        )
        if (step.discarded > 0) Text("حُذفت ${step.discarded} جمل غير موثّقة")
        Spacer(Modifier.height(8.dp))
    }
}
