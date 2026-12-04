package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.ExecutionTools
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.execution.TaskOrder
import org.ecangi.agent.iaaa.execution.TaskRunner

/** What the owner may press for a task in each state (pure, tested). */
enum class LongTaskAction(val label: String) {
    APPROVE("موافقة وتنفيذ"), DENY("رفض"), PAUSE("إيقاف مؤقت"), RESUME("استئناف"), CANCEL("إلغاء"), DELETE("حذف"),
    HAPPENED("حصلت فعلاً، أكمل"), NOT_HAPPENED("لم تحصل، أعِدها"), CONFIRM("النتيجة صحيحة، تابع")
}

/** [unproven] = a finished task without independent proof that he has not confirmed (tasks after it wait — T7-002). */
fun longTaskActions(state: State, unproven: Boolean = false): List<LongTaskAction> = when {
    state == State.AWAITING_CONFIRMATION -> listOf(LongTaskAction.CONFIRM, LongTaskAction.CANCEL)   // he can always stop it
    state == State.COMPLETED && unproven -> listOf(LongTaskAction.CONFIRM, LongTaskAction.DELETE)
    state == State.WAITING_FOR_APPROVAL -> listOf(LongTaskAction.APPROVE, LongTaskAction.DENY)
    state == State.OUTCOME_UNKNOWN -> listOf(LongTaskAction.HAPPENED, LongTaskAction.NOT_HAPPENED, LongTaskAction.CANCEL)
    state == State.PAUSED -> listOf(LongTaskAction.RESUME, LongTaskAction.CANCEL)
    state.terminal -> listOf(LongTaskAction.DELETE)
    else -> listOf(LongTaskAction.PAUSE, LongTaskAction.CANCEL)
}

fun longTaskStateLabel(state: State): String = when (state) {
    State.CREATED, State.PLANNED -> "خطة جاهزة"; State.WAITING_FOR_APPROVAL -> "تنتظر موافقتك"; State.QUEUED -> "بالدور"
    State.RUNNING -> "قيد التنفيذ"; State.WAITING_FOR_RESOURCE -> "تنتظر الإنترنت أو الخدمة"; State.RETRYING -> "ستُعاد المحاولة"
    State.PAUSED -> "متوقفة"; State.VERIFYING -> "قيد التحقق"; State.COMPLETED -> "اكتملت (انظر ✓ و? لكل خطوة)"
    State.AWAITING_CONFIRMATION -> "تنتظر تأكيدك للنتيجة"
    State.FAILED -> "توقفت"; State.CANCELLED -> "أُلغيت"
    State.OUTCOME_UNKNOWN -> "انقطعت خطوة أثناء تنفيذها: تحقّق إن حصلت"
}

fun priorityMark(p: Int) = when (p) { TaskOrder.HIGH -> " ⬆ عاجلة"; TaskOrder.LOW -> " ⬇ غير عاجلة"; else -> "" }

fun goalLabel(s: org.ecangi.agent.iaaa.execution.GoalStore.Status) = when (s) {
    org.ecangi.agent.iaaa.execution.GoalStore.Status.ACTIVE -> "جارٍ"; org.ecangi.agent.iaaa.execution.GoalStore.Status.DONE -> "تحقّق"
    org.ecangi.agent.iaaa.execution.GoalStore.Status.OVERDUE -> "فات موعده"; org.ecangi.agent.iaaa.execution.GoalStore.Status.STOPPED -> "توقّف"
    org.ecangi.agent.iaaa.execution.GoalStore.Status.REVIEW -> "انتهت الخطة — هل تحقّق الهدف؟"
}

/** The step he is asked about, with what approving it allows (from ExecutionPolicy, never from the model). */
fun approvalLine(task: ExecutionStore.Task): String {
    val s = task.current ?: return ""
    val what = when (ExecutionPolicy.levelOf(s.tool)) {
        ExecutionPolicy.Level.REVERSIBLE -> "موافقة واحدة لكل الخطوات القابلة للتراجع في هذه المهمة"
        ExecutionPolicy.Level.PER_OPERATION -> "موافقة لهذه العملية فقط"
        ExecutionPolicy.Level.FREE -> "تنفَّذ دون زر تأكيد"
        else -> "يحتاج وجودك على الهاتف"
    }
    // What will actually run (recipient, text, file name…), not only the model's title.
    return "الخطوة ${task.next + 1}: ${s.title} (${s.tool}) — $what\nالتفاصيل كاملة: ${s.args}"   // all of what his approval covers
}

@Composable
fun LongTasksDialog(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf(emptyList<ExecutionStore.Task>()) }
    var goals by remember { mutableStateOf(emptyMap<String, org.ecangi.agent.iaaa.execution.GoalStore.Goal>()) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    suspend fun refresh() {
        tasks = withContext(Dispatchers.IO) { runCatching { ExecutionTasks.store(context).all().reversed() } }
            .onFailure { problem = "تعذّر فتح ملف المهام الآن؛ لم يتغيّر شيء." }.getOrDefault(tasks)
        goals = withContext(Dispatchers.IO) { runCatching { ExecutionTasks.goals(context).all().associateBy { it.id } }.getOrDefault(goals) }
    }
    LaunchedEffect(Unit) { while (isActive) { refresh(); delay(1_500L) } }

    fun act(task: ExecutionStore.Task, a: LongTaskAction) = scope.launch {
        busy = true
        runCatching { withContext(Dispatchers.IO) {
            val store = ExecutionTasks.store(context)
            when (a) {
                LongTaskAction.APPROVE -> if (task.current?.let { TaskRunner.approve(store, task.id,
                    System.currentTimeMillis(), it.id, ExecutionPolicy.stepHash(it)) } == true) {
                    // Do not disable this panel's Pause and Cancel for the duration of an attended step.
                    ExecutionTasks.runWhileHeIsHere(context, task.id)
                } else error("تغيّرت خطوة الموافقة. راجع المهمة من جديد.")
                LongTaskAction.DENY -> {
                    val shown = task.current ?: error("تغيّرت خطوة الموافقة.")
                    store.apply(task.id, Event.DENIED, "refused by the owner", guard = { candidate ->
                        candidate.current?.let { it.id == shown.id && ExecutionPolicy.stepHash(it) == ExecutionPolicy.stepHash(shown) } == true
                    })?.let { ExecutionTasks.notify(context, it) } ?: error("تغيّرت خطوة الموافقة.")
                }
                LongTaskAction.HAPPENED, LongTaskAction.NOT_HAPPENED -> {
                    val shown = task.current ?: error("تغيّرت الخطوة.")
                    if (!TaskRunner.resolveUnknown(store, task.id, a == LongTaskAction.HAPPENED, shown))
                        error("الخطوة ما زالت تنتهي أو تغيّرت. راجع المهمة من جديد.")
                    store.get(task.id)?.let { ExecutionTasks.notify(context, it) }
                }
                LongTaskAction.PAUSE -> {
                    if (!TaskRunner.pause(store, task.id)) error("تغيّرت حالة المهمة، ولم يتأكد إيقافها مؤقتاً.")
                    store.get(task.id)?.let { ExecutionTasks.notify(context, it) }
                }
                LongTaskAction.RESUME -> store.apply(task.id, Event.RESUME, "resumed by the owner")
                LongTaskAction.CANCEL -> {
                    if (!TaskRunner.cancel(store, task.id)) error("تغيّرت حالة المهمة، ولم يتأكد إلغاؤها.")
                    store.get(task.id)?.let { ExecutionTasks.notify(context, it) }
                }
                LongTaskAction.DELETE -> if (!store.delete(task.id)) problem = "لا يمكن حذفها الآن: مهمة لاحقة تعتمد عليها، أو هي دليل الخطة الحالية لهدف."
                LongTaskAction.CONFIRM -> TaskRunner.acceptResult(store, task.id)   // B03: he accepts a result without proof
            }
            ExecutionTasks.schedule(context)
        } }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; problem = "تعذّر تنفيذ الطلب: ${it.message ?: it.javaClass.simpleName}" }
        refresh(); busy = false
    }

    AlertDialog(onDismissRequest = onClose, title = { Text("المهام الطويلة") },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                problem?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                if (tasks.isEmpty()) item { Text("لا توجد مهام. اطلب من إيجل مهمة على مراحل وستظهر هنا.") }
                items(tasks, key = { it.id }) { t ->
                    Column(Modifier.padding(bottom = 14.dp)) {
                        goals[t.goalId]?.let { g -> Text("🎯 ${g.text.take(80)} — ${goalLabel(g.status)} · خطة ${g.version}" +
                            (if (t.planVersion != g.version) " (خطة قديمة)" else ""), style = MaterialTheme.typography.labelMedium)
                            if (g.status == org.ecangi.agent.iaaa.execution.GoalStore.Status.REVIEW) TextButton(enabled = !busy, onClick = { scope.launch {
                                withContext(Dispatchers.IO) { runCatching { ExecutionTasks.goals(context).confirm(g.id, g.version, ExecutionTasks.store(context).all()) } }
                                refresh() } }) { Text("نعم، تحقّق الهدف") } }
                        Text(t.goal + priorityMark(t.priority), style = MaterialTheme.typography.titleSmall)
                        if (!t.state.terminal && !TaskOrder.ready(t, tasks)) Text("تنتظر مهمة قبلها (أو تأكيدك لنتيجتها)", style = MaterialTheme.typography.bodySmall)
                        Text(longTaskStateLabel(t.state), color = MaterialTheme.colorScheme.primary)
                        if (t.state == State.WAITING_FOR_APPROVAL || t.state == State.OUTCOME_UNKNOWN) Text(approvalLine(t))
                        Text(StepVerifier.report(t).lines().drop(1).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                        t.audit.lastOrNull()?.detail?.takeIf { it.isNotBlank() }?.let { Text("آخر حدث: $it", style = MaterialTheme.typography.bodySmall) }
                        if (t.cancelAfterReconciliation) Text("أُلغي باقي العمل. تحقّق فقط مما إذا كانت الخطوة الجارية قد حصلت.")
                        Row { longTaskActions(t.state, t.state == State.COMPLETED && !StepVerifier.allVerified(t) && !t.resultConfirmed)
                            .filterNot { t.cancelAfterReconciliation && it == LongTaskAction.CANCEL }.forEach { a ->
                                val label = if (!t.cancelAfterReconciliation) a.label else when (a) {
                                    LongTaskAction.HAPPENED -> "حصلت؛ لا تتابع"
                                    LongTaskAction.NOT_HAPPENED -> "لم تحصل؛ لا تتابع"
                                    else -> a.label
                                }
                                TextButton(enabled = !busy, onClick = { act(t, a) }) { Text(label) }
                            } }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("إغلاق") } })
}
