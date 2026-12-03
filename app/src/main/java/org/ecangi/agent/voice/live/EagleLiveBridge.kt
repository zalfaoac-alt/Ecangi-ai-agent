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
import org.ecangi.agent.cleanv2.TemporaryChat
import org.ecangi.agent.cleanv2.VoiceApprovalAudit
import org.ecangi.agent.cleanv2.VoiceResponse
import org.ecangi.agent.cleanv2.VoiceSettings
import org.ecangi.agent.cleanv2.ActionHonesty
import org.ecangi.agent.cleanv2.forgetPreview
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.ecangi.agent.iaaa.cite.DeepAnalysis
import org.ecangi.agent.iaaa.research.DeepResearchEngine
import org.ecangi.agent.iaaa.research.ExaPages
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
    data class Result(val written: String, val spoken: String, val safeActionStatus: String? = null,
        val status: String = "ANSWER", val failed: Boolean = false)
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
            if (call.id.isNullOrBlank() || call.id!!.length > 256) return reply("INVALID_REQUEST")
            if (synchronized(seen) { !seen.add(call.id!!) }) return reply("DUPLICATE_OR_LIMIT")
            if (!confirmRequest(question) || !available()) return reply("NOT_AUTHORIZED")
            val answer = runCore(question)
            if (!available()) return reply("CANCELLED")
            // A failed outcome never reaches the unconditional ANSWER return below.
            if (answer.failed) return reply("CORE_UNAVAILABLE", FAILED_OUTCOME_TEXT)
            // The request dialog explicitly permits a fixed, non-private open-app status only.
            answer.safeActionStatus?.let { return reply(answer.status, it) }
            if (!confirmShare(answer) || !available()) return reply("SHARE_NOT_AUTHORIZED")
            return reply("ANSWER", answer.spoken)
        } finally {
            busy.set(false)
        }
    }

    companion object {
        const val FAILED_OUTCOME_TEXT = "تعذر إكمال الطلب. لم يتم تأكيد نجاحه."
        const val NAME = "ask_eagle"
        val instruction = "You are Eagle's voice interface, not a second assistant. For EVERY substantive user request and follow-up, call ask_eagle once with the user's exact spoken words, without rewriting, expanding or combining commands. " +
            "This includes app opening, screen reading, counting, arithmetic, memory, questions, research and other available tools. Use one call for a multi-step request. Do not answer or claim success independently. " +
            "Read the ANSWER faithfully, keeping its exact numbers and qualifications. For QUEUED or RUNNING, read the acknowledgement exactly, including task number; never claim completion. Other statuses are not success; read their fixed explanation if present. For task status/result or cancellation, forward the owner's exact words, e.g. حالة المهمة رقم 1 or ألغ المهمة رقم 1. Never call status or cancel autonomously and never retry a device action automatically. Then listen for the next request."
        fun tools() = listOf(Tool.functionDeclarations(listOf(FunctionDeclaration(
            NAME, "Forward any substantive spoken request or follow-up to Eagle's existing agent. The local agent determines authorization, tools and result.",
            mapOf("question" to Schema.string("The exact user request, without added instructions."))))))
    }
}

/** A session-scoped adapter. Never executes a model-generated request without the owner's local confirmation. */
internal class LiveEagleOwnerUi(
    private val context: Context,
    private val sessionActive: () -> Boolean,
    private val language: VoiceSettings.Language,
    private val confirm: suspend (String, String, String) -> Boolean,
    private val authority: LiveVoiceAuthority,
    private val shareAnswers: Boolean,
    private val history: MutableList<ChatMessage>,
    private val tasks: LiveTaskBroker,
    private val coreActive: () -> Boolean
) {
    private fun available() = sessionActive() && !ScreenPolicy.stopped.get()
    private val bridge = EagleLiveBridge(::available,
        { question ->
            authority.claim(question, android.os.SystemClock::elapsedRealtime) ||
                (available() && confirm("تأكيد نص الأمر الصوتي", question, "تنفيذ الطلب"))
        },
        { question -> tasks.dispatch(question, ::runCore, ::runPublicResearch) },
        { answer -> shareAnswers || confirm("نتيجة Eagle — هل تسمح بإرسالها إلى Google للنطق؟",
            answer.written + "\n\nالنص المسموع:\n" + answer.spoken, "السماح بالنطق") })

    /** Suspend in the separate tool worker, never in the Firebase receive collector. */
    suspend fun handle(call: FunctionCallPart): FunctionResponsePart {
        if (!available()) return LiveToolPump.failure(call, "OWNER_UNAVAILABLE")
        return try {
            withTimeout(120_000) { bridge.handle(call) }
        } catch (_: TimeoutCancellationException) { LiveToolPump.failure(call, "TIMEOUT") }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { LiveToolPump.failure(call, "CORE_UNAVAILABLE") }
    }

    /** Isolated public research: no screen, file, memory or write tools, and no mutating fallback. */
    private suspend fun runPublicResearch(question: String): EagleLiveBridge.Result = withContext(Dispatchers.IO) {
        check(coreActive() && !ScreenPolicy.stopped.get())
        val folder = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "live-research-").toFile()
        try {
            ScreenPolicy.stoppable {
                val web = WebSearchNativeTool(tavilyKey = { GroqKeyStore(context, "tavily").read() })
                val ledger = SourceLedger(folder)
                val read = ModelProviderFactory.createReadWebTool(ledger)
                val provider = ModelProviderFactory.create(context)
                val preference = VoiceResponse.Preference(language, VoiceSettings.Answer.SHORT)
                val system = preference.attach(DeepAnalysis.systemFor(question, ChatTurn.systemMessages(
                    listOf(web, read).map { it.definition.name to it.definition.description }, emptyList(),
                    java.time.LocalDate.now().toString(), java.time.ZoneId.systemDefault().id)))
                val result = DeepResearchEngine(provider, web, read, preferOriginal = ChatTurn::preferOriginal,
                    exa = ExaPages({ GroqKeyStore(context, "exa").read() }, ledger)).run(question, system)
                    ?: error("NO_VERIFIABLE_RESEARCH_RESULT")
                currentCoroutineContext().ensureActive()
                val reply = ChatTurn.reply(result, AnswerSourceFlow(), { "تعذّر استخراج الإجابة: " + it }, question = question)
                val voice = VoiceResponse.prepare(reply.message.content, language, false,
                    VoiceResponse.qualification(reply, language),
                    ActionHonesty.verifiedSpeech(reply.message.content, ToolLimitEnding.languageOf(question)))
                EagleLiveBridge.Result(voice.written, voice.spoken, failed = LiveOutcome.failed(result, question))
            }
        } finally { folder.deleteRecursively() }
    }

    private suspend fun runCore(question: String): EagleLiveBridge.Result = coroutineScope {
        check(coreActive() && !ScreenPolicy.stopped.get())
        android.util.Log.i("EagleLive", "CORE_STARTED")
        val memory = MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }
        val approvals = SessionToolApproval(toolLookup = { DocumentsModule.approvalPreview(it) }, describeForget = { args -> forgetPreview(memory, args) })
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
            val approvalUncertain = audit.detect(result.toolResults)
            val voice = VoiceResponse.prepare(reply.message.content, language, false,
                VoiceResponse.qualification(reply, language),
                ActionHonesty.verifiedSpeech(reply.message.content, ToolLimitEnding.languageOf(question)),
                approvalUncertain)
            history.add(ChatMessage("user", question))
            history.add(reply.message)
            while (history.size > 10) history.removeAt(0)
            // No special-case answer replaces the core's result: an open-and-count request
            // must return its count or its actual limitation, not just "application opened".
            android.util.Log.i("EagleLive", "CORE_RESULT_READY")
            val failed = LiveOutcome.failed(result, question)
            // A confirmed, verified standalone app opening needs no second disclosure approval:
            // send only a fixed acknowledgement, never the app's screen contents or private answer.
            val openStatus = if (failed || approvalUncertain || shareAnswers) null else withContext(Dispatchers.IO) {
                LiveOpenStatus.forRequest(question, result.toolResults) { name ->
                    org.ecangi.agent.iaaa.screen.AppLauncher.find(context, name)
                        ?.takeIf { LiveVoiceAuthority.normalize(it.first) == LiveVoiceAuthority.normalize(name) }
                        ?.second
                }
            }
            ensureActive()
            EagleLiveBridge.Result(voice.written, voice.spoken, safeActionStatus = openStatus, failed = failed)
        } finally { watcher.cancelAndJoin() }
    }
}
