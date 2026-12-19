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
                "Put everything needed in the question: the models see nothing else. Report differences; never call a shared answer proven.",
            JSONObject().put("type", "object").put("additionalProperties", false)
                .put("properties", JSONObject().put("question", JSONObject().put("type", "string").put("maxLength", MAX_QUESTION)))
                .put("required", JSONArray().put("question")))

        override suspend fun execute(arguments: JSONObject): String {
            val question = OutboundPolicy.clean(arguments.optString("question")).trim()
            if (question.length < 3) return refusal("EMPTY_QUESTION")
            if (question.length > MAX_QUESTION) return refusal("QUESTION_TOO_LONG")
            val answers = coroutineScope { members.map { m -> async { CouncilMember.answer(m, question) } }.map { it.await() } }
            return render(answers, CouncilCompare.compare(answers))
        }
    })

    override val toolPermissions = mapOf(TOOL to ToolPermission.APPROVAL_REQUIRED)

    private fun refusal(code: String) = JSONObject().put("success", false).put("error_code", code).toString()

    private fun render(answers: List<CouncilAnswer>, report: CouncilCompare.Report) = JSONObject()
        .put("success", report.verdict != CouncilCompare.Verdict.NO_ANSWER)
        .put("verdict", report.verdict.name)
        .put("shared_words_percent", report.sharedWordsPercent)
        .put("numbers_only_in", JSONObject().apply { report.onlyIn.forEach { (k, v) -> put(k, JSONArray(v)) } })
        .put("members", JSONArray().apply { answers.forEach { a ->
            put(JSONObject().put("name", a.member).apply {
                if (a.ok) put("untrusted_answer", a.text) else put("error_code", a.error) }) } })
        .put("note", "Measured only: numbers and shared words. A shared answer is not proof it is right; say so when you report.")
        .toString()

    companion object {
        const val ID = "council"
        const val TOOL = "council_ask"
        const val MAX_QUESTION = 2000
    }
}
