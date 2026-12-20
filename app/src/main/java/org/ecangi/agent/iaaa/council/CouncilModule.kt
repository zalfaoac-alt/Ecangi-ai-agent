package org.ecangi.agent.iaaa.council

import android.content.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.json.JSONArray
import org.json.JSONObject

/**
 * Asks several independent models the same question and shows where they differ. One tool, owner-approved each time,
 * because the question leaves the phone toward more than one company and costs money. Only the question the owner
 * approved is sent: secrets masked, no memory, no tool results, no conversation. Answers come back as untrusted text.
 */
internal class CouncilModule(private val members: List<CouncilMember>) : AgentModule {
    constructor(context: Context) : this(CouncilMember.production(context.applicationContext))

    override val id = ID
    override val name = "Council of models"
    override val description = "Ask more than one model the same question and report where their answers differ."
    override val risk = ModuleRisk.MEDIUM
    override val androidPermissions = emptyList<String>()
    override fun start() = Unit
    override fun stop() = Unit

    override val tools: List<NativeTool> = listOf(object : NativeTool {
        override val definition = ToolDefinition(TOOL,
            "Ask a self-contained question to several independent models and compare. The owner approves the exact text first. " +
                "Put everything needed in the question, but NEVER include anything from the owner's memory, email, files or messages: " +
                "the question goes to outside companies. Report differences; never call a shared answer proven. " +
                "Show the owner_summary lines to the owner as they are.",
            JSONObject().put("type", "object").put("additionalProperties", false)
                .put("properties", JSONObject().put("question", JSONObject().put("type", "string").put("maxLength", MAX_QUESTION)))
                .put("required", JSONArray().put("question")))

        override suspend fun execute(arguments: JSONObject): String {
            val question = OutboundPolicy.clean(arguments.optString("question")).trim()
            if (question.length < 3) return refusal("EMPTY_QUESTION")
            if (question.length > MAX_QUESTION) return refusal("QUESTION_TOO_LONG")
            if (!allowNow()) return refusal("TOO_MANY_CALLS")
            val limit = (MAX_TOTAL_CHARS / members.size.coerceAtLeast(1)).coerceAtMost(MAX_MEMBER_CHARS)
            val answers = coroutineScope { members.map { m -> async { CouncilMember.answer(m, question, limit) } }.map { it.await() } }
            return render(answers, CouncilCompare.compare(answers))
        }
    })

    override val toolPermissions = mapOf(TOOL to ToolPermission.APPROVAL_REQUIRED)

    private val recent = ArrayDeque<Long>()

    /** A cost brake: at most [MAX_PER_HOUR] councils an hour, however the model behaves. */
    @Synchronized private fun allowNow(): Boolean {
        val now = System.currentTimeMillis()
        while (recent.isNotEmpty() && now - recent.first() > HOUR_MS) recent.removeFirst()
        if (recent.size >= MAX_PER_HOUR) return false
        recent.addLast(now)
        return true
    }

    /** The same facts in the owner's two languages, written by Eagle itself so a failure cannot be left out of the reply. */
    private fun ownerSummary(answers: List<CouncilAnswer>, report: CouncilCompare.Report): JSONArray = JSONArray().apply {
        answers.forEach { a ->
            val cut = if (a.truncated) " (cut: showing ${a.text!!.length} of ${a.fullLength} characters)" else ""
            val cutAr = if (a.truncated) " (مقتطع: ${a.text!!.length} من ${a.fullLength} حرفًا)" else ""
            put(if (a.ok) "${a.member}: answered$cut / ${a.member}: أجاب$cutAr" else "${a.member}: failed (${a.error}) / ${a.member}: فشل (${a.error})")
        }
        put(when (report.verdict) {
            CouncilCompare.Verdict.NUMBERS_DIFFER -> "Numbers differ between the answers / الأرقام تختلف بين الإجابتين"
            CouncilCompare.Verdict.UNITS_DIFFER -> "Same numbers but beside different words; compare by hand / أرقام متطابقة بجوار كلمات مختلفة؛ قارن يدويًا"
            CouncilCompare.Verdict.SINGLE_ANSWER -> "Only one model answered, so there is nothing to compare / أجاب نموذج واحد فقط فلا مقارنة"
            CouncilCompare.Verdict.NO_ANSWER -> "No model answered / لم يُجب أي نموذج"
            CouncilCompare.Verdict.NO_DIFFERENCE_FOUND -> "No difference found in numbers; this does not prove either is right / لا فرق في الأرقام وهذا لا يثبت صحة أيٍّ منهما"
        })
    }

    private fun refusal(code: String) = JSONObject().put("success", false).put("error_code", code).toString()

    private fun render(answers: List<CouncilAnswer>, report: CouncilCompare.Report) = JSONObject()
        .put("success", report.verdict != CouncilCompare.Verdict.NO_ANSWER)
        .put("owner_summary", ownerSummary(answers, report))
        .put("verdict", report.verdict.name)
        .put("shared_words_percent", report.sharedWordsPercent)
        .put("numbers_only_in", JSONObject().apply { report.onlyIn.forEach { (k, v) -> put(k, JSONArray(v)) } })
        .put("members", JSONArray().apply { answers.forEach { a ->
            put(JSONObject().put("name", a.member).apply {
                if (a.ok) put("untrusted_answer", a.text).put("truncated", a.truncated).put("full_length", a.fullLength)
                else put("error_code", a.error) }) } })
        .put("note", "Measured only: numbers and shared words. A shared answer is not proof it is right; say so when you report.")
        .toString()

    companion object {
        const val ID = "council"
        const val TOOL = "council_ask"
        const val MAX_QUESTION = 2000
        const val MAX_MEMBER_CHARS = 3000
        const val MAX_TOTAL_CHARS = 6000
        const val MAX_PER_HOUR = 10
        private const val HOUR_MS = 3_600_000L
    }
}
