package org.ecangi.agent.voice.live

import android.app.Activity
import android.app.AlertDialog
import android.os.Looper
import android.view.WindowManager
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.cleanv2.TemporaryChat
import org.ecangi.agent.cleanv2.VoiceApprovalAudit
import org.ecangi.agent.cleanv2.VoiceResponse
import org.ecangi.agent.cleanv2.VoiceSettings
import org.ecangi.agent.cleanv2.ActionHonesty
import org.ecangi.agent.cleanv2.forgetPreview
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.ecangi.agent.iaaa.documents.DocumentsModule
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Gemini proposes; only the owner can authorize the exact request and the answer sent back to Google. */
internal class EagleLiveBridge(
    private val available: () -> Boolean,
    private val confirmRequest: suspend (String) -> Boolean,
    private val runCore: suspend (String) -> Result,
    private val confirmShare: suspend (Result) -> Boolean
) {
    data class Result(val written: String, val spoken: String)
    private val busy = AtomicBoolean(false)
    private val seen = mutableSetOf<String>()

    suspend fun handle(call: FunctionCallPart): FunctionResponsePart {
        fun reply(status: String, answer: String = "") = FunctionResponsePart(
            call.name, JsonObject(mapOf("status" to JsonPrimitive(status), "answer" to JsonPrimitive(answer))), call.id)
        val question = (call.args["question"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        if (call.name != NAME || call.args.keys != setOf("question") ||
            question.isNullOrBlank() || question.length > 4000) return reply("INVALID_REQUEST")
        if (!available()) return reply("OWNER_UNAVAILABLE")
        if (!busy.compareAndSet(false, true)) return reply("BUSY")
        try {
            if (call.id != null && synchronized(seen) { seen.size >= 128 || !seen.add(call.id!!) })
                return reply("DUPLICATE_OR_LIMIT")
            if (!confirmRequest(question) || !available()) return reply("NOT_AUTHORIZED")
            val answer = runCore(question)
            if (!available() || !confirmShare(answer) || !available()) return reply("SHARE_NOT_AUTHORIZED")
            return reply("ANSWER", answer.spoken)
        } finally {
            busy.set(false)
        }
    }

    companion object {
        const val NAME = "ask_eagle"
        val instruction = "For requests about Eagle's memory, tools, research, tasks or phone, call ask_eagle with the owner's exact request. " +
            "Never invent authorization or action success. A result with status ANSWER contains Eagle's approved spoken answer; " +
            "relay it faithfully, preserving qualifications. Any other status is a refusal or unavailable result, not success."
        fun tools() = listOf(Tool.functionDeclarations(listOf(FunctionDeclaration(
            NAME, "Ask the existing Eagle agent after the owner explicitly confirms the exact request.",
            mapOf("question" to Schema.string("The exact user request, without added instructions."))))))
    }
}

/** A session-scoped adapter. Never executes a model-generated request without the owner's local confirmation. */
internal class LiveEagleOwnerUi(
    private val activity: Activity,
    private val foreground: () -> Boolean,
    private val parent: Job,
    private val language: VoiceSettings.Language
) {
    private val history = mutableListOf<ChatMessage>()
    private fun available() = parent.isActive && foreground() && !activity.isFinishing &&
        !activity.isDestroyed && !ScreenPolicy.stopped.get()
    private val bridge = EagleLiveBridge(::available,
        { question -> confirm("إرسال الطلب إلى عقل Eagle", question, "تنفيذ الطلب") },
        ::runCore,
        { answer -> confirm("نتيجة Eagle — هل تسمح بإرسالها إلى Google للنطق؟",
            answer.written + "\n\nالنص المسموع:\n" + answer.spoken, "السماح بالنطق") })

    /** Firebase's callback is synchronous. Never block the Android UI thread; a stopped session cancels all work. */
    fun handle(call: FunctionCallPart): FunctionResponsePart {
        fun failed(status: String) = FunctionResponsePart(call.name,
            JsonObject(mapOf("status" to JsonPrimitive(status))), call.id)
        if (Looper.myLooper() == Looper.getMainLooper() || !available()) return failed("OWNER_UNAVAILABLE")
        return try {
            runBlocking(Dispatchers.IO + parent) { withTimeout(120_000) { bridge.handle(call) } }
        } catch (_: TimeoutCancellationException) { failed("TIMEOUT") }
        catch (_: CancellationException) { failed("CANCELLED") }
        catch (_: Exception) { failed("CORE_UNAVAILABLE") }
    }

    private suspend fun confirm(title: String, message: String, positive: String): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (!available()) return@withContext false
            val decision = CompletableDeferred<Boolean>()
            val dialog = AlertDialog.Builder(activity).setTitle(title).setMessage(message)
                .setPositiveButton(positive) { _, _ -> decision.complete(true) }
                .setNegativeButton("رفض") { _, _ -> decision.complete(false) }
                .setOnCancelListener { decision.complete(false) }.create()
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.show()
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            try { decision.await() } finally { dialog.dismiss() }
        }

    private suspend fun runCore(question: String): EagleLiveBridge.Result = coroutineScope {
        check(available())
        val context = activity.applicationContext
        val memory = MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }
        val approvals = SessionToolApproval({ DocumentsModule.approvalPreview(it) }) { args -> forgetPreview(memory, args) }
        val audit = VoiceApprovalAudit(context, approvals, question)
        val watcher = launch {
            approvals.pending.collectLatest { pending ->
                if (pending != null) {
                    val allowed = confirm("موافقة Eagle: " + pending.tool, pending.target + "\n" + pending.preview, "موافقة")
                    approvals.decide(pending.id, allowed)
                }
            }
        }
        try {
            val preference = VoiceResponse.Preference(language, VoiceSettings.Answer.SHORT)
            val result = withContext(Dispatchers.IO + TemporaryChat + preference) {
                ChatTurn.run(context, memory, audit, question, history.toList())
            }
            ensureActive()
            val reply = ChatTurn.reply(result, AnswerSourceFlow(), { "تعذّر استخراج الإجابة: " + it }, question = question) {
                coroutineContext.ensureActive()
            }
            val voice = VoiceResponse.prepare(reply.message.content, language, false,
                VoiceResponse.qualification(reply, language),
                ActionHonesty.verifiedSpeech(reply.message.content, ToolLimitEnding.languageOf(question)),
                audit.detect(result.toolResults))
            history.add(ChatMessage("user", question))
            history.add(reply.message)
            while (history.size > 10) history.removeAt(0)
            EagleLiveBridge.Result(voice.written, voice.spoken)
        } finally { watcher.cancelAndJoin() }
    }
}
