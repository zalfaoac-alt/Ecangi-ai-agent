package org.ecangi.agent.voice.live

import android.content.Context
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
    private val confirmShare: suspend (Result) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis
) {
    data class Result(val written: String, val spoken: String, val safeActionStatus: String? = null, val publicOnly: Boolean = false)
    private val busy = AtomicBoolean(false)
    private val seen = mutableSetOf<String>()
    @Volatile private var running: Pair<String, Long>? = null
    @Volatile private var last: String = "NONE"

    /** True state of the one Eagle task, for the model to report instead of starting another. */
    private fun statusReply(call: FunctionCallPart): FunctionResponsePart {
        val current = running
        val text = if (current != null) "RUNNING for ${(now() - current.second) / 1000}s: ${current.first}" else "IDLE; last result: $last"
        return FunctionResponsePart(call.name, JsonObject(mapOf("status" to JsonPrimitive(if (current != null) "RUNNING" else "IDLE"),
            "answer" to JsonPrimitive(text))), call.id)
    }

    suspend fun handle(call: FunctionCallPart): FunctionResponsePart {
        fun reply(status: String, answer: String = "") = FunctionResponsePart(
            call.name, JsonObject(mapOf("status" to JsonPrimitive(status), "answer" to JsonPrimitive(answer))), call.id)
        if (call.name == STATUS_NAME) return statusReply(call)
        val question = (call.args["question"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        if (call.name != NAME || call.args.keys != setOf("question") ||
            question.isNullOrBlank() || question.length > 4000) return reply("INVALID_REQUEST")
        if (!available()) return reply("OWNER_UNAVAILABLE")
        if (!busy.compareAndSet(false, true)) {
            val current = running
            return reply("RUNNING", "An Eagle task is already running" + (current?.let { ": " + it.first } ?: "") +
                ". Do not send another request. Tell the owner it is still in progress.")
        }
        running = question to now()
        try {
            if (call.id != null && synchronized(seen) { seen.size >= 128 || !seen.add(call.id!!) })
                return reply("DUPLICATE_OR_LIMIT")
            if (!confirmRequest(question) || !available()) { last = "NOT_AUTHORIZED"; return reply("NOT_AUTHORIZED") }
            val answer = runCore(question)
            if (!available()) return reply("CANCELLED")
            // The request dialog explicitly permits a fixed, non-private open-app status only.
            answer.safeActionStatus?.let { return reply("ANSWER", it) }
            if (!answer.publicOnly && !confirmShare(answer) || !available()) return reply("SHARE_NOT_AUTHORIZED")
            last = "ANSWER"
            return reply("ANSWER", answer.spoken)
        } finally {
            running = null
            busy.set(false)
        }
    }

    companion object {
        const val NAME = "ask_eagle"
        const val STATUS_NAME = "eagle_status"
        val instruction = "For requests about Eagle's memory, tools, research, tasks or phone, call ask_eagle with the owner's exact request. " +
            "Never invent authorization or action success. A result with status ANSWER contains Eagle's approved spoken answer; " +
            "relay it faithfully, preserving qualifications. Any other status is a refusal or unavailable result, not success. " +
            "Only one Eagle task runs at a time: if the owner asks what is happening, or a task takes long, call eagle_status " +
            "instead of ask_eagle and report its answer; never repeat a request that is RUNNING."
        fun tools() = listOf(Tool.functionDeclarations(listOf(FunctionDeclaration(
            NAME, "Ask the owner's Eagle agent on this phone to do the request " +
                "(open apps, read files, memory, tasks, research). " +
                "The owner approves on the phone screen where needed.",
            mapOf("question" to Schema.string("The exact user request, without added instructions."))),
            FunctionDeclaration(STATUS_NAME, "Report whether an Eagle task is running now and what the last result was. Takes no arguments.", emptyMap()))))
    }
}

/** A session-scoped adapter. Never executes a model-generated request without the owner's local confirmation. */
internal class LiveEagleOwnerUi(
    private val context: Context,
    private val sessionActive: () -> Boolean,
    private val parent: Job,
    private val language: VoiceSettings.Language,
    private val confirm: suspend (String, String, String) -> Boolean,
    private val heard: () -> String = { "" },
    private val authorizeRequest: suspend (String, suspend () -> Boolean) -> Boolean = { _, confirm -> confirm() }
) {
    private fun heardNote(): String =
        heard().trim().let { if (it.isEmpty()) "" else "\n\nما سمعه Eagle من كلامك:\n" + it }
    private val history = mutableListOf<ChatMessage>()
    private fun available() = parent.isActive && sessionActive() && !ScreenPolicy.stopped.get()
    private val bridge = EagleLiveBridge(::available,
        // The owner's own voice was just transcribed: his request needs no second approval. Risky steps still ask by tier.
        { question -> authorizeRequest(question) { confirm("إرسال الطلب إلى عقل Eagle", question + heardNote() + "\n\nالموافقة تشمل إبلاغ Gemini بحالة فتح التطبيق فقط دون مشاركة بيانات الشاشة.", "تنفيذ الطلب") } },
        ::runCore,
        { answer -> confirm("نتيجة Eagle — هل تسمح بإرسالها إلى Google للنطق؟",
            answer.written + "\n\nالنص المسموع:\n" + answer.spoken, "السماح بالنطق") })

    /** Runs in the transport's tool worker: cancelling this one request cancels its work, not the whole session. */
    suspend fun handle(call: FunctionCallPart): FunctionResponsePart {
        fun failed(status: String, spoken: String = "") = LiveToolPump.failure(call, status, spoken)
        if (!available()) return failed("OWNER_UNAVAILABLE")
        return try {
            withContext(Dispatchers.IO) { withTimeout(120_000) { bridge.handle(call) } }
        } catch (_: TimeoutCancellationException) {
            failed("TIMEOUT", "انتهت مهلة الطلب ولم تتأكد النتيجة. تحقّق قبل إعادة المحاولة.")
        }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed("CORE_UNAVAILABLE") }
    }

    private suspend fun runCore(question: String): EagleLiveBridge.Result = coroutineScope {
        check(available())
        android.util.Log.i("EagleLive", "CORE_STARTED")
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
            val result = withContext(Dispatchers.IO + preference) {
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
            val safeStatus = if (audit.detect(result.toolResults)) null else LiveOpenStatus.from(result.toolResults)
            android.util.Log.i("EagleLive", if (safeStatus != null) "OPEN_STATUS_READY" else "CORE_RESULT_REQUIRES_SHARE_CONSENT")
            EagleLiveBridge.Result(voice.written, voice.spoken, safeStatus,
                publicOnly = VoiceSharePolicy.publicOnly(
                    result.toolResults.map { it.name }, personalContextAttached = true))
        } finally { watcher.cancelAndJoin() }
    }
}
