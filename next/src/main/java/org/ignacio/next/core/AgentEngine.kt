package org.ignacio.next.core

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ignacio.next.device.DeviceAccessService
import org.ignacio.next.device.DeviceActions
import org.ignacio.next.device.SensitiveAction
import org.ignacio.next.device.UiReceipt
import org.ignacio.next.network.ApiFailure
import org.ignacio.next.network.CloudGateway
import org.ignacio.next.network.CloudResponse
import org.ignacio.next.network.PublicResearch
import org.ignacio.next.tasks.AgentWorker

/**
 * Sole owner-command entry point. Device actions NEVER pass through the model.
 * Cloud-generated text is never interpreted as a new owner command.
 */
class AgentEngine(private val context: Context, private val store: EncryptedRepository,
    private val cloud: CloudGateway = CloudGateway(),
    private val research: PublicResearch = PublicResearch(),
    private val device: DeviceActions = DeviceActions(context)) {

    suspend fun submit(chatId: String, ownerText: String, mode: WorkMode): String {
        val prompt = ownerText.trim()
        require(prompt.isNotEmpty() && prompt.length <= 16000) { "Invalid request" }
        require(store.snapshot().conversations.any { it.id == chatId }) {
            "Unknown conversation; request was not executed"
        }
        val intent = IntentRouter.classify(prompt)
        val safeBackground = intent is OwnerIntent.Conversation
        if (mode == WorkMode.BACKGROUND && !safeBackground) {
            val message = "Phone UI actions require an active, foreground session. " +
                "Use Reply now to open or control another app."
            store.append(chatId, Message.make("assistant", message))
            return message
        }
        store.append(chatId, Message.make("user", prompt))
        val task = StoredTask.make(chatId, prompt, mode)
        store.putTask(task)
        if (mode == WorkMode.BACKGROUND) {
            val work = OneTimeWorkRequestBuilder<AgentWorker>()
                .setInputData(workDataOf("taskId" to task.id))
                .setConstraints(Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(task.id,
                ExistingWorkPolicy.KEEP, work)
            return "Task queued in background. Result will appear in this conversation."
        }
        return execute(task)
    }

    private fun update(task: StoredTask, message: String, state: TaskStatus): String {
        store.append(task.chatId, Message.make("assistant", message))
        store.updateTask(task.id, state, message)
        return message
    }

    suspend fun execute(task: StoredTask): String {
        val state = store.snapshot().tasks.firstOrNull { it.id == task.id }
            ?: return "Task record unavailable"
        if (state.state !in setOf(TaskStatus.QUEUED, TaskStatus.RUNNING))
            return "This task has already been processed."
        store.updateTask(task.id, TaskStatus.RUNNING, "Executing")
        return try {
            when (val intent = IntentRouter.classify(task.prompt)) {
                is OwnerIntent.OpenApplication -> {
                    val receipt = device.launch(intent.requestedName)
                    update(task, formatReceipt(receipt),
                        if (receipt.status == "NOT_EXECUTED") TaskStatus.FAILED else TaskStatus.COMPLETED)
                }
                OwnerIntent.InspectScreen -> {
                    val receipt = withContext(Dispatchers.Main) { device.inspect() }
                    update(task, formatReceipt(receipt),
                        if (receipt.status == "READ_ONLY") TaskStatus.COMPLETED else TaskStatus.FAILED)
                }
                is OwnerIntent.TapVisible -> control(task, "tap", intent.label)
                is OwnerIntent.TypeVisible -> control(task, "type", intent.value)
                OwnerIntent.ScrollVisible -> {
                    val pkg = DeviceAccessService.foregroundPackage()
                    if (pkg.isBlank()) update(task, "No active app. Enable phone access.",
                        TaskStatus.FAILED)
                    else {
                        val receipt = device.scroll(pkg)
                        update(task, formatReceipt(receipt),
                            if (receipt.status == "NOT_EXECUTED") TaskStatus.FAILED
                            else TaskStatus.COMPLETED)
                    }
                }
                is OwnerIntent.Conversation -> conversation(task, intent)
            }
        } catch (e: Exception) {
            update(task, "Task failed: ${e.javaClass.simpleName}. No success was claimed.",
                TaskStatus.FAILED)
        }
    }

    private fun formatReceipt(result: UiReceipt): String =
        "Status: ${result.status}\n${result.detail}" +
        if (result.packageName.isNotBlank()) "\nApp: ${result.packageName}" else ""

    private suspend fun control(task: StoredTask, action: String, target: String): String {
        val packageName = DeviceAccessService.foregroundPackage()
        if (packageName.isBlank()) return update(task,
            "No connected foreground app. Open an app and enable Accessibility.",
            TaskStatus.FAILED)
        if (SensitiveAction.needsConfirmation(action, target, packageName)) {
            val approval = ApprovalRequest.new(task.chatId, packageName, action, target,
                "${action.uppercase()}: ${target.take(100)}\nApp: ${packageName}\n" +
                "Approve this exact operation, or Deny. A model response cannot approve it.")
            store.addApproval(approval)
            return update(task, "Approval required for ${action} in ${packageName}. " +
                "No action was executed.", TaskStatus.NEEDS_APPROVAL)
        }
        val result = if (action == "tap") device.tap(target, packageName)
                     else device.type(target, packageName)
        return update(task, formatReceipt(result),
            if (result.status == "NOT_EXECUTED") TaskStatus.FAILED else TaskStatus.COMPLETED)
    }

    suspend fun decide(approvalId: String, allow: Boolean): String {
        val request = store.snapshot().approvals.firstOrNull { it.id == approvalId }
            ?: return "Approval already handled or not found."
        store.clearApproval(approvalId)
        val related = store.snapshot().tasks.firstOrNull {
            it.chatId == request.chatId && it.state == TaskStatus.NEEDS_APPROVAL
        }
        if (!allow) {
            related?.let { store.updateTask(it.id, TaskStatus.CANCELLED, "Denied by owner") }
            val message = "Denied. No action executed."
            store.append(request.chatId, Message.make("assistant", message))
            return message
        }
        if (DeviceAccessService.foregroundPackage() != request.packageName) {
            val message = "Foreground app changed. Approval expired; no action executed."
            related?.let { store.updateTask(it.id, TaskStatus.FAILED, message) }
            store.append(request.chatId, Message.make("assistant", message))
            return message
        }
        val result = when (request.action) {
            "tap" -> device.tap(request.target, request.packageName)
            "type" -> device.type(request.target, request.packageName)
            else -> UiReceipt("NOT_EXECUTED", "Unknown approved action")
        }
        val detail = formatReceipt(result)
        related?.let { store.updateTask(it.id, if (result.status == "NOT_EXECUTED")
            TaskStatus.FAILED else TaskStatus.COMPLETED, detail) }
        store.append(request.chatId, Message.make("assistant", detail))
        return detail
    }

    private suspend fun conversation(task: StoredTask, intent: OwnerIntent.Conversation): String {
        val snapshot = store.snapshot()
        val chat = snapshot.conversations.firstOrNull { it.id == task.chatId }
            ?: return update(task, "Conversation not found.", TaskStatus.FAILED)
        val config = snapshot.config
        val lang = IntentRouter.responseLanguage(task.prompt)
        val sources = if (intent.research) research.search(task.prompt) else null
        val evidence = sources?.asEvidence().orEmpty()
        val history = chat.messages.dropLast(1)
        val result = cloud.complete(config, history, task.prompt, evidence,
            deep = intent.deep || intent.research && config.deepReasoning,
            language = lang)
        return when (result) {
            is CloudResponse.Answer -> {
                val appendix = if (intent.research && sources?.leads.isNullOrEmpty()) {
                    if (lang == "ar")
                        "\n\nتنبيه: لم تُسترجع مصادر ويب موثقة؛ لا تعتمد على معلومات حديثة دون تحقق."
                    else "\n\nNote: live sources were unavailable; current claims need verification."
                } else ""
                update(task, result.text + appendix, TaskStatus.COMPLETED)
            }
            is CloudResponse.Error -> update(task,
                ApiFailure.localized(result, lang), TaskStatus.FAILED)
        }
    }
}
