package org.ecangi.agent.iaaa.execution

import android.content.Context
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.json.JSONArray
import org.json.JSONObject

/**
 * Research steps of a long task (the owner's "مهمة خلفية"). A research step reads public pages and keeps only the
 * sentences it can quote from a page it read in that step. The checking rules are the ones that were audited
 * before the merge (moved here unchanged): a claim without a literal quote from a read source is discarded.
 * The citations are kept in the task store as their own field (never truncated, never filtered as secrets).
 */
object ResearchStep {
    const val TOOL = "research_step"
    const val MAX_STEPS = 12

    /** One sentence the research step can quote from a page it read: the text is the quote, byte for byte. */
    data class Citation(val text: String, val quote: String, val sourceId: String) {
        init {
            require(text == quote && text.isNotBlank()) { "text_not_quote" }
            require(sourceId.isNotBlank()) { "unknown_source" }
        }
    }
    data class Verified(val citations: List<Citation>, val discarded: Int) {
        init {
            require(citations.isNotEmpty()) { "unverified_claim" }
            require(discarded >= 0)
        }
    }
    class VerificationFailure(val code: String) : IllegalArgumentException(code)

    /** The owner's lines become one research step each (1 to 12 non-empty lines, each at most 4000 characters). */
    fun plan(text: String): List<String> {
        val steps = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        require(steps.size in 1..MAX_STEPS) { "المهمة تحتاج بين 1 و12 سطراً غير فارغ؛ الحد الأقصى 12 خطوة" }
        require(steps.all { it.length <= 4000 }) { "كل خطوة يجب ألا تتجاوز 4000 حرف" }
        return steps
    }

    /** The instruction a research step carries (its args are {"instruction": ...}). */
    fun instruction(step: ExecutionStore.Step): String =
        runCatching { JSONObject(step.args).optString("instruction") }.getOrDefault("")

    /** The quotes a finished research step kept, as the owner sees them (null when it kept none). */
    fun answer(step: ExecutionStore.Step): String? = parse(step.citations).takeIf { it.isNotEmpty() }
        ?.joinToString("\n") { it.text }

    /** How many claims were discarded as unsupported in this step. */
    fun discarded(citations: String): Int = runCatching { JSONObject(citations).optInt("discarded") }.getOrDefault(0)

    /** The stored citations of a step, read back exactly as they were saved. */
    fun parse(citations: String): List<Citation> = runCatching {
        val array = JSONObject(citations).getJSONArray("citations")
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Citation(o.getString("text"), o.getString("quote"), o.getString("sourceId"))
        }
    }.getOrDefault(emptyList())

    /** Previous steps' kept quotes are context only (never a citation source for this step). */
    fun prompt(previous: List<ExecutionStore.Step>, instruction: String): String {
        val answers = previous.mapNotNull { answer(it) }
        if (answers.isEmpty()) return instruction
        return "Previous step results (context only, NOT a citation source):\n" +
            answers.joinToString("\n") +
            "\nUse sourceIds only from read_web_page calls made during THIS step; " +
            "reread original pages before supporting a claim.\nCurrent step: " + instruction
    }

    /** Runs one research step and returns its verified citations as the JSON the store keeps. */
    suspend fun run(context: Context, prompt: String): String {
        val readWeb = ModelProviderFactory.createReadWebTool(SourceLedger(context.filesDir))
        val search = WebSearchNativeTool(tavilyKey = { GroqKeyStore(context, "tavily").read() })
        val tools = listOf<NativeTool>(search, readWeb)
        val permissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
        val provider = ModelProviderFactory.create(context)
        val response = NativeToolOrchestrator(provider, tools, permissions).run(prompt)
        currentCoroutineContext().ensureActive()
        // Only this step's successful read_web_page observations supply permissible citations.
        val verified = verifiedFinal(response.text, AnswerSourceFlow().sessionSources(response.toolResults))
        val array = JSONArray()
        verified.citations.forEach { c -> array.put(JSONObject().put("text", c.text).put("quote", c.quote).put("sourceId", c.sourceId)) }
        return JSONObject().put("citations", array).put("discarded", verified.discarded).toString()
    }

    /** A model's claim that it checked something is not itself source evidence. */
    fun selfVerificationClaim(text: String): Boolean = Regex(
        "(?iu)(تحققت(?:ُ| فعلياً| فعليا)?|تحققنا|راجعت(?:ُ| المصدر| الصفحة)?|" +
            "اطلعت على (?:المصدر|الصفحة)|قمنا بالتحقق|" +
            "\\b(?:i|we) (?:verified|checked|reviewed)\\b)"
    ).containsMatchIn(text)

    /** Accept a legacy fact {text,quote,sourceId} or a typed fact {type:"fact",text,quote,sourceId}; nothing else. */
    fun normalizedFactClaim(item: JSONObject?): JSONObject? {
        if (item == null) return null
        val typed = item.has("type")
        if (typed && item.optString("type") != "fact") return null
        val expected = if (typed) 4 else 3
        if (item.length() != expected || !item.has("text") ||
            !item.has("quote") || !item.has("sourceId")) return null
        return JSONObject().put("text", item.opt("text"))
            .put("quote", item.opt("quote")).put("sourceId", item.opt("sourceId"))
    }

    /** Each claim is independently checked; only supported literal citations survive. */
    fun verifiedFinal(raw: String, sources: Map<String, String>): Verified {
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end < start) throw VerificationFailure("verification_failed")
        val rows = try { JSONArray(raw.substring(start, end + 1)) }
            catch (_: Exception) { throw VerificationFailure("verification_failed") }
        if (rows.length() == 0) throw VerificationFailure("verification_failed")
        val checker = AnswerSourceFlow()
        val supported = mutableListOf<Citation>()
        var discarded = 0
        var lastReason = "unverified_claim"
        for (i in 0 until rows.length()) {
            val claim = normalizedFactClaim(rows.optJSONObject(i))
            if (claim == null) {
                discarded++
                lastReason = "verification_failed"
                continue
            }
            val text = claim.optString("text")
            if (selfVerificationClaim(text)) {
                discarded++
                lastReason = "unverified_claim"
                continue
            }
            val verdict = checker.verifyClaims(JSONArray().put(claim).toString(), sources)
            val verified = verdict.lines?.singleOrNull()
            if (verified?.status == AnswerSourceFlow.Status.SUPPORTED &&
                verified.quote != null && verified.sourceId != null) {
                // Match the actual source substring: the saved text must equal quote byte for byte.
                supported += Citation(
                    verified.quote, verified.quote, verified.sourceId)
            } else {
                discarded++
                lastReason = verified?.reason ?:
                    verdict.displayText.substringAfter("(السبب: ", "verification_failed")
                        .substringBefore(')')
                if (lastReason == "missing_quote" || lastReason == "missing_source_id")
                    lastReason = "unverified_claim"
            }
        }
        if (supported.isEmpty()) throw VerificationFailure(lastReason)
        return Verified(supported, discarded)
    }
}
