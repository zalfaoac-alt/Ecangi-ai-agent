package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.ActionTitles
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.GoalStore
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskOrder
import java.util.Locale

/** What a step does, by the name he knows it by. */
internal fun stepAction(step: ExecutionStore.Step): String =
    ActionTitles.of(step.tool, Locale.getDefault().language) ?: step.tool.replace('_', ' ')

/** Everything the step holds, in his language and not as the program writes it. */
internal fun stepDetails(step: ExecutionStore.Step): String =
    ApprovalWords.lines(step.args, Locale.getDefault().language == "ar")?.let { "\n" + it } ?: step.args

/** The last thing that happened to a task when it was his doing or an outside cause; its state says the rest. */
internal fun lastEvent(e: ExecutionStore.AuditEvent): String? = when (e.event) {
    Event.APPROVED.name -> tr("وُوفِق عليها بطلبك.")
    Event.DENIED.name -> tr("رُفضت بطلبك.")
    Event.PAUSE.name -> tr("توقفت مؤقتاً بطلبك.")
    Event.RESUME.name -> tr("استؤنفت بطلبك.")
    Event.CANCEL.name -> if (e.detail.startsWith(ExecutionStore.BLOCKED)) tr("أُلغيت لأن مهمة قبلها لم تكتمل.") else tr("أُلغيت بطلبك.")
    Event.RESOURCE_BACK.name -> tr("عاد ما كانت تنتظره.")
    else -> null
}

fun priorityMark(p: Int) = when (p) { TaskOrder.HIGH -> tr(" ⬆ عاجلة"); TaskOrder.LOW -> tr(" ⬇ غير عاجلة"); else -> "" }

fun goalLabel(s: GoalStore.Status) = when (s) {
    GoalStore.Status.ACTIVE -> tr("جارٍ"); GoalStore.Status.DONE -> tr("تحقّق")
    GoalStore.Status.OVERDUE -> tr("فات موعده"); GoalStore.Status.STOPPED -> tr("توقّف")
    GoalStore.Status.REVIEW -> tr("انتهت الخطة — هل تحقّق الهدف؟")
}

/** The step he is asked about, with what approving it allows (from ExecutionPolicy, never from the model). */
fun approvalLine(task: ExecutionStore.Task): String {
    val s = task.current ?: return ""
    val what = when (ExecutionPolicy.levelOf(s.tool)) {
        ExecutionPolicy.Level.REVERSIBLE -> tr("موافقة واحدة لكل الخطوات القابلة للتراجع في هذه المهمة")
        ExecutionPolicy.Level.PER_OPERATION -> tr("موافقة لهذه العملية فقط")
        else -> tr("يحتاج وجودك على الهاتف")
    }
    // A grouped approval must show the actual arguments of every remaining reversible operation it covers.
    val covered = if (ExecutionPolicy.levelOf(s.tool) == ExecutionPolicy.Level.REVERSIBLE)
        task.steps.withIndex().filter { it.index >= task.next &&
            ExecutionPolicy.levelOf(it.value.tool) == ExecutionPolicy.Level.REVERSIBLE }
    else listOf(IndexedValue(task.next, s))
    return covered.joinToString("\n") { (index, step) ->
        tr("الخطوة %s: %s (%s) — %s\nالتفاصيل كاملة: %s", index + 1, step.title, stepAction(step), what, stepDetails(step))
    }
}
