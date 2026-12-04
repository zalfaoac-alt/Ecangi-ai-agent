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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.ResearchStep
import org.ecangi.agent.iaaa.execution.ResearchTasks
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.execution.TaskRunner

/** Pure panel selectors are also unit tested; Compose renders only these task states. */
internal fun incompleteTasks(tasks: List<ExecutionStore.Task>) = tasks.filter { ResearchTasks.section(it) == "incomplete" }
internal fun completedTasks(tasks: List<ExecutionStore.Task>) = tasks.filter { it.state == TaskMachine.State.COMPLETED }
internal fun cancelledTasks(tasks: List<ExecutionStore.Task>) = tasks.filter { it.state == TaskMachine.State.CANCELLED }
internal fun taskTitle(task: ExecutionStore.Task): String = task.goal
internal fun checkpointShowsChatTimestamp() = false
internal fun approvedDeletionId(target: String?, confirmed: Boolean): String? =
    target?.takeIf { confirmed }
/** Input busy state belongs exclusively to normal conversation, never WorkManager. */
internal fun conversationBusy(normalBusy: Boolean, @Suppress("UNUSED_PARAMETER")
    backgroundTasks: List<ExecutionStore.Task>) = normalBusy
/** A normal chat Stop never stops background tasks. */
internal fun stopNormalConversation(onNormalStop: () -> Unit) = onNormalStop()
internal fun stopFeedback(wasStopped: Boolean): String? =
    if (wasStopped) "تم إيقاف المهمة" else null
internal fun completedAtLabel(completedAt: Long?): String? = completedAt?.let {
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(it))
}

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
    onError: (String) -> Unit,
    auxiliaryBusy: Boolean = false,
    listening: Boolean = false,
    attachment: String? = null,
    onRemoveAttachment: () -> Unit = {},
    onTalk: (() -> Unit)? = null,
    talking: Boolean = false
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val store = remember(app) { ExecutionTasks.store(app) }
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf<List<ExecutionStore.Task>>(emptyList()) }
    var panelOpen by remember { mutableStateOf(false) }
    val notificationPrefs = remember(app) {
        app.getSharedPreferences("ignacio_background_notification", 0)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var unavailable by remember { mutableStateOf(false) }
    var refreshRequest by remember { mutableIntStateOf(0) }
    fun damaged() { tasks = emptyList(); unavailable = true }
    suspend fun <T> storage(block: suspend () -> T): T? = try {
        withContext(Dispatchers.IO) { block() }
    } catch (_: SecureJson.Damaged) {
        damaged()
        null
    }
    fun refresh() { refreshRequest++ }
    LaunchedEffect(store, refreshRequest) {
        val first = storage {
            TaskRunner.recover(store, System.currentTimeMillis())
            ExecutionTasks.schedule(app)
            ResearchTasks.all(store)
        } ?: return@LaunchedEffect
        tasks = first
        unavailable = false
        if (refreshRequest == 0 && incompleteTasks(tasks).isNotEmpty()) panelOpen = true
        while (isActive) {
            delay(1500)
            tasks = storage { ResearchTasks.all(store) } ?: break
        }
    }
    var longTasksOpen by remember { mutableStateOf(false) }
    fun create() {
        if (busy || input.isBlank()) return
        if (unavailable) { panelOpen = true; return }
        try { ResearchStep.plan(input) }
            catch (e: IllegalArgumentException) { onError(e.message ?: "خطة غير صالحة"); return }
        if (Build.VERSION.SDK_INT >= 33 &&
            !notificationPrefs.getBoolean("asked", false)) {
            notificationPrefs.edit().putBoolean("asked", true).apply()
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        scope.launch {
            try {
                if (storage { ResearchTasks.create(store, input); ExecutionTasks.schedule(app) } == null) {
                    panelOpen = true
                    return@launch
                }
                onInputChange("")
                panelOpen = true
                refresh()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { onError("تعذّر إنشاء المهمة: ${e.message ?: e.javaClass.simpleName}") }
        }
    }
    Column {
        Row {
            TextButton(onClick = { panelOpen = true }) {
                Text(if (unavailable) "المهام الخلفية غير متاحة" else "المهام الخلفية (${incompleteTasks(tasks).size})")
            }
            TextButton(onClick = { longTasksOpen = true }) { Text("المهام الطويلة") }
        }
        org.ecangi.agent.cleanv2.OwnerStopBar()
        ChatInputBar(input, onInputChange, conversationBusy(busy, tasks) || auxiliaryBusy,
            onSend = onSend, onStop = { stopNormalConversation(onNormalStop) },
            onAttach = onAttach, onVoice = onVoice,
            onBackgroundTask = { create() }, listening = listening, attachment = attachment, onRemoveAttachment = onRemoveAttachment,
            onTalk = onTalk, talking = talking)
    }
    if (longTasksOpen) LongTasksDialog(onClose = { longTasksOpen = false })
    if (panelOpen) BackgroundTasksPanel(tasks,
        onClose = { panelOpen = false },
        onResume = { id -> scope.launch {
            if (storage { ResearchTasks.resume(store, id); ExecutionTasks.schedule(app) } != null) refresh()
        } },
        onStop = { id ->
            // Audit B06: a stop from the panel is announced like any other change of state.
            val stopped = storage { ResearchTasks.stop(store, id).also { store.get(id)?.let { t -> ExecutionTasks.notify(app, t) } } }
            stopped ?: false
        },
        onDelete = { id -> scope.launch {
            if (storage { ResearchTasks.delete(store, id) } != null) refresh()
        } },
        onRefresh = { refresh() }, unavailable = unavailable)
}

@Composable
fun BackgroundTasksPanel(
    tasks: List<ExecutionStore.Task>, onClose: () -> Unit,
    onResume: (String) -> Unit, onStop: suspend (String) -> Boolean,
    onDelete: (String) -> Unit, onRefresh: () -> Unit, unavailable: Boolean = false
) {
    val scope = rememberCoroutineScope()
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var stopMessage by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("المهام الخلفية") },
        text = {
            Column {
                if (stopMessage != null) Text(stopMessage!!, color = MaterialTheme.colorScheme.primary)
                if (unavailable) Text(ExecutionTasks.STORE_UNAVAILABLE, color = MaterialTheme.colorScheme.error)
                else if (tasks.isEmpty()) Text("لا توجد مهام محفوظة")
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    if (incompleteTasks(tasks).isNotEmpty()) item {
                        Text("المهام غير المكتملة", style = MaterialTheme.typography.titleMedium)
                    }
                    items(incompleteTasks(tasks), key = { it.id }) { task ->
                        Column(Modifier.padding(bottom = 12.dp)) {
                            Text(taskTitle(task), style = MaterialTheme.typography.titleSmall)
                            Text("${task.state.name} · الخطوة ${task.next + 1} من ${task.steps.size}")
                            task.audit.lastOrNull()?.detail?.takeIf { it.isNotBlank() }?.let { Text("السبب: $it") }
                            Row {
                                if (task.state == TaskMachine.State.PAUSED)
                                    TextButton(onClick = { onResume(task.id) }) { Text("استئناف") }
                                if (!task.state.terminal)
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
    deleteTarget?.takeUnless { unavailable }?.let { id ->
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
private fun StepCheckpoints(task: ExecutionStore.Task) {
    task.steps.filter { it.state == ExecutionStore.StepState.DONE || it.state == ExecutionStore.StepState.EXECUTED }.forEach { step ->
        Text(ResearchStep.instruction(step), style = MaterialTheme.typography.titleSmall)
        completedAtLabel(task.updated)?.let { Text("اكتملت: $it") }
        val lines = ResearchStep.parse(step.citations).map {
            AnswerSourceFlow.Line(it.text, AnswerSourceFlow.Status.SUPPORTED, it.sourceId, it.quote)
        }
        if (lines.isNotEmpty()) ChatMessageItem(
            ChatMessage("assistant", ResearchStep.answer(step).orEmpty()),
            onSpeak = {}, sourceLines = lines, showTimestamp = checkpointShowsChatTimestamp()
        )
        if (ResearchStep.discarded(step.citations) > 0) Text("حُذفت ${ResearchStep.discarded(step.citations)} جمل غير موثّقة")
        Spacer(Modifier.height(8.dp))
    }
}
