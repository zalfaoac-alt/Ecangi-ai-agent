package org.ecangi.agent.iaaa.council

import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Asks several independent models the same question and shows where they differ. One tool, owner-approved each time:
 * the question leaves the phone toward more than one company and costs money. The owner sees the exact text and which
 * of its words did not come from his own messages. Answers come back as untrusted text and are shown to him by the app
 * itself ([org.ecangi.agent.cleanv2.CouncilReceipt]), not only through the main model's retelling.
 */
internal class CouncilModule(
    private val members: List<CouncilMember>,
    private val brakeFile: File? = null,
) : AgentModule {
    constructor(context: Context) : this(CouncilMember.production(context.applicationContext),
        File(context.applicationContext.noBackupFilesDir, "council_brake.txt"))

    override val id = ID
    override val name = "Council of models"
    override val description = "Ask more than one model the same question and report where their answers differ."
    override val risk = ModuleRisk.MEDIUM
    override val androidPermissions = emptyList<String>()

    private val lock = Any()
    private var stopped = false
    private val running = HashSet<Job>()

    override fun start() = synchronized(lock) { stopped = false }

    /** Disabling the module ends any council in flight and refuses new ones; one lock makes check and cancel atomic. */
    override fun stop() = synchronized(lock) { stopped = true; running.toList().forEach { it.cancel() } }

    override val tools: List<NativeTool> = listOf(object : NativeTool {
        override val definition = ToolDefinition(TOOL, DESCRIPTION,
            JSONObject().put("type", "object").put("additionalProperties", false)
                .put("properties", JSONObject().put("question",
                    JSONObject().put("type", "string").put("maxLength", MAX_QUESTION)))
                .put("required", JSONArray().put("question")))

        override suspend fun execute(arguments: JSONObject): String =
            cleaned(arguments)?.let { ask(it) } ?: refusal("INVALID_ARGUMENTS")
    })

    override val toolPermissions = mapOf(TOOL to ToolPermission.APPROVAL_REQUIRED)

    private suspend fun ask(question: String): String {
        val tooShort = question.length < MIN_QUESTION
        val tooLong = question.length > MAX_QUESTION
        return if (tooShort || tooLong) refusal(if (tooShort) "EMPTY_QUESTION" else "QUESTION_TOO_LONG")
        else coroutineScope {
            val own = coroutineContext[Job]!!   // only this council is cancelled by a stop, not the whole chat run
            // Checking the stop flag and registering the run happen under the lock stop() takes, so a stop can never
            // fall between them and let a new council start.
            val admitted = synchronized(lock) { if (stopped) false else { running += own; true } }
            if (!admitted) return@coroutineScope refusal("MODULE_STOPPED")
            try {
                brake()?.let { return@coroutineScope refusal(it) }
                fit(members.map { m -> async { CouncilMember.answer(m, question,
                    MAX_MEMBER_CHARS) } }.map { it.await() })
            } finally {
                synchronized(lock) { running -= own }
            }
        }
    }

    /** Serialises and shrinks the answers until the whole JSON is valid and inside the tool-output limit. */
    private fun fit(answers: List<CouncilAnswer>): String {
        var limit = MAX_MEMBER_CHARS
        var current = answers
        while (true) {
            val out = render(current, CouncilCompare.compare(current))
            // Never returns an oversize result: below the usual floor it keeps shrinking, down to no text at all.
            if (out.length <= MAX_OUTPUT_CHARS || limit == 0) return out
            limit = if (limit > MIN_MEMBER_CHARS) limit * SHRINK_NUM / SHRINK_DEN else limit / 2
            if (limit < SMALLEST_CUT) limit = 0
            current = current.map { it.cutTo(limit) }
        }
    }

    private val recent = ArrayDeque<Long>()
    private var loaded = false

    /**
     * The brake survives a restart. A missing file is a first run; a file that exists but cannot be read counts as a
     * full hour of use (the cost safeguard is never silently reset) and heals itself when that hour has passed.
     */
    private fun load() {
        if (loaded) return
        loaded = true
        val file = brakeFile?.takeIf { it.exists() } ?: return
        val times = runCatching { file.readLines().filter { it.isNotBlank() }.map { it.trim().toLong() } }.getOrNull()
        val now = System.currentTimeMillis()
        (times?.sorted() ?: List(MAX_PER_HOUR) { now }).forEach { recent.addLast(it) }
    }

    /** A cost brake: at most [MAX_PER_HOUR] councils an hour. Returns a refusal code, or null when allowed. */
    @Synchronized private fun brake(): String? {
        load()
        val now = System.currentTimeMillis()
        while (recent.isNotEmpty() && (now - recent.first() > HOUR_MS || recent.first() > now)) recent.removeFirst()
        val saved = if (recent.size >= MAX_PER_HOUR) null else {
            recent.addLast(now)
            brakeFile?.let { f -> runCatching { f.writeText(recent.joinToString("\n")) }.isSuccess } ?: true
        }
        if (saved == false) recent.removeLast()
        return when (saved) { null -> "TOO_MANY_CALLS"; false -> "BRAKE_UNAVAILABLE"; else -> null }
    }

    private fun refusal(code: String) = JSONObject().put("success", false).put("error_code", code)
        .apply {
            if (code == "TOO_MANY_CALLS") put("limit_scope", "counted over the last hour, kept across restarts")
        }.toString()

    private fun render(answers: List<CouncilAnswer>, report: CouncilCompare.Report) = JSONObject()
        .put("success", report.verdict != CouncilCompare.Verdict.NO_ANSWER)
        .put("verdict", report.verdict.name)
        .put("shared_words_percent", report.sharedWordsPercent)
        .put("numbers_only_in", JSONObject().apply { report.onlyIn.forEach { (k, v) -> put(k, JSONArray(v)) } })
        .put("comparison_limits", JSONArray(report.limits))
        .put("members", JSONArray().apply { answers.forEach { put(member(it)) } })
        .put("note", NOTE)
        .toString()

    private fun member(a: CouncilAnswer) = JSONObject().put("name", a.member)
        .put("model", "not reported by the provider")
        .put("asks_by_council", 1)
        // The shared retry and fallback logic may send more than one request per ask; the providers do not report it.
        .put("provider_attempts", "not_reported").put("cost", "unknown")
        .apply {
            if (a.ok) {
                put("untrusted_answer", a.text).put("truncated", a.truncated)
                    .put("full_length", maxOf(a.fullLength, a.text!!.length)).put("provider_cut", a.providerCut)
            } else {
                put("error_code", a.error)
            }
        }

    companion object {
        /**
         * The exact text that would leave the phone: only a string "question" and no other field. The approval card
         * and the call use this same function, so what the owner approves is what is sent. null = not valid.
         */
        fun cleaned(arguments: JSONObject): String? {
            val raw = arguments.opt("question") as? String
            return raw?.takeIf { arguments.length() == 1 }?.let { OutboundPolicy.clean(it).trim() }
        }

        const val ID = "council"
        const val TOOL = "council_ask"
        const val MIN_QUESTION = 3
        const val MAX_QUESTION = 2000
        const val MAX_MEMBER_CHARS = 3000
        const val MIN_MEMBER_CHARS = 200
        private const val SHRINK_NUM = 3
        private const val SHRINK_DEN = 4
        private const val SMALLEST_CUT = 16
        const val MAX_OUTPUT_CHARS = 7000
        const val MAX_PER_HOUR = 10
        private const val HOUR_MS = 3_600_000L
        private const val NOTE = "Measured only: numbers and shared words. A shared answer is not proof it is right."
        private const val DESCRIPTION = "Ask a self-contained question to several independent models and compare. " +
            "The owner approves the exact text first and is shown which words are not his own. " +
            "NEVER include anything from the owner's memory, email, files or messages: the question goes to outside " +
            "companies, and secret masking is only partial. Report differences; never call a shared answer proven."
    }
}
