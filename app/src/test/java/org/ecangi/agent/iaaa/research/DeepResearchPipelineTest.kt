package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.cite.AnswerVerification
import org.ecangi.agent.iaaa.cite.ChatAnswerAssembler
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status
import org.ecangi.agent.iaaa.cite.SemanticJudge
import org.ecangi.agent.iaaa.cite.SemanticSupport
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C5 Batch 2, AUD-04 [scripted provider + controlled sources, real DeepResearchEngine and real verification]: what the
 * engine itself does with evidence (original-language quotes, learnings checked against their quotes, duplication,
 * same-site, conflicts, bounded recovery, unfamiliar script) is verified; the model's own choices (which languages to
 * search) are scripted here, so only their transmission is verified, not the model's judgement. No network.
 */
class DeepResearchPipelineTest {
    private val official = "a0000000-0000-4000-8000-000000000001"
    private val blog = "a0000000-0000-4000-8000-000000000002"
    private val other = "a0000000-0000-4000-8000-000000000003"
    private val repost = "a0000000-0000-4000-8000-000000000004"
    private val georgian = "a0000000-0000-4000-8000-000000000005"
    private val empty = "a0000000-0000-4000-8000-000000000006"
    private val frQuote = "Le taux de TVA de 10 % s'applique à la restauration sur place depuis 2014."
    private val blogQuote = "Restaurants in France pay a VAT rate of 5.5 percent in 2025."
    private val otherQuote = "Restaurants in France pay a VAT rate of 10 percent in 2025."
    private val kaQuote = "საქართველოში რესტორნების დღგ 18 პროცენტია 2025 წელს."
    private val pages = mapOf(
        "https://www.impots.gouv.fr/tva-restauration" to (
        official to "Taux de TVA. $frQuote Les boissons alcoolisées relèvent du taux normal."),
        "https://blog.example.com/vat" to (blog to "Travel tips. $blogQuote Tipping is optional."),
        "https://blog.example.com/vat-2" to (other to "Update. $otherQuote Prices vary."),
        "https://mirror.example.org/vat" to (repost to "Repost. $blogQuote Read more."),
        "https://www.revenue.example.ge/vat" to (georgian to "გადასახადები. $kaQuote"),
        "https://news.example.net/exempt" to (
        empty to "Some restaurants may be exempt under special regimes, the article says."))
    private val results = mapOf(
        "taux TVA restauration France 2025" to listOf("https://www.impots.gouv.fr/tva-restauration",
        "https://www.revenue.example.ge/vat"),
        "restaurant VAT France 2025" to listOf("https://blog.example.com/vat", "https://blog.example.com/vat-2",
        "https://mirror.example.org/vat"),
        "restaurant VAT exemptions France" to listOf("https://news.example.net/exempt"))

    private val searches = mutableListOf<String>()
    private val prompts = mutableListOf<String>()

    private val search = object : NativeTool {
        override val definition = ToolDefinition("web_search", "", JSONObject())
        override suspend fun execute(arguments: JSONObject): String {
            val q = arguments.getString("query"); searches += q
            return JSONObject().put("results", JSONArray(results[q].orEmpty().map {
                JSONObject().put("url", it) })).toString()
        }
    }
    private val read = object : NativeTool {
        override val definition = ToolDefinition("read_web_page", "", JSONObject())
        override suspend fun execute(arguments: JSONObject): String {
            val url = arguments.getString("url"); val (id, text) = pages.getValue(url)
            return JSONObject().put("url", url).put("success", true).put("httpCode", 200).put("sourceId",
                id).put("text", text).toString()
        }
    }

    private fun learning(text: String, id: String, quote: String) =
        JSONObject().put("text", text).put("sourceId", id).put("quote", quote)

    private val model = object : LLMProvider {
        var calls = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            calls++
            val p = messages.getJSONObject(messages.length() - 1).getString("content"); prompts += p
            val out = when {
                p.contains("Nothing verifiable was found") -> """{"queries":[{"query":"tva restauration bofip","goal":"primary source"}]}"""
                "Split the request" in p -> """{"parts":["rate","exceptions"]}"""
                "Judge the state" in p -> "{}"
                "Which of these pages" in p -> """{"read":[1,2,3,4,5,6]}"""
                "The part to answer now: exceptions" in p ->
                    """{"queries":[{"query":"restaurant VAT exemptions France","goal":"exceptions"}]}"""
                p.contains("Write the web searches") -> """{"queries":[
                    {"query":"taux TVA restauration France 2025","goal":"official rate in the original language"},
                    {"query":"restaurant VAT France 2025","goal":"secondary sources"}]}"""
                p.contains("Extract every learning") -> JSONObject().put("followUps", JSONArray()).put("learnings",
                    JSONArray().apply {
                    if (p.contains(official)) put(
                        learning("Le taux de TVA de 10 % s'applique à la restauration sur place", official, frQuote))
                    if (p.contains(georgian)) put(learning("Georgian restaurants pay 18 percent VAT", georgian,
                        kaQuote))
                    if (p.contains(blog)) put(learning("Restaurants in France pay a VAT rate of 5.5 percent", blog,
                        blogQuote))
                    if (p.contains(other)) put(learning("Restaurants in France pay a VAT rate of 10 percent", other,
                        otherQuote))
                    if (p.contains(repost)) put(learning("Restaurants in France pay a VAT rate of 5.5 percent", repost,
                        blogQuote))
                    if (p.contains(empty)) put(learning("Restaurants are exempt from VAT", empty,
                        "All restaurants are fully exempt from VAT in France."))
                }).toString()
                p.contains("For each numbered item") -> """{"items":[{"i":1,"verdict":"supported"},{"i":2,"verdict":"supported"}]}"""
                else -> JSONObject().put("mode", "research")
                    .put("answer", "Restaurants in France apply a 10% VAT rate to on-site dining [1]. One travel " +
                        "blog reports 5.5 percent instead [2].")
                    .put("citations", JSONArray().put(JSONObject().put("n", 1).put("sourceId", official).put("quote",
                        frQuote))
                        .put(JSONObject().put("n", 2).put("sourceId", blog).put("quote", blogQuote))).toString()
            }
            return ModelTurn(out)
        }
    }

    @Test fun theRealPipelineKeepsEvidenceHonest() = runBlocking {
        SemanticSupport.clear()
        val answer = DeepResearchEngine(model, search, read)
            .run("What VAT rate applies to restaurants in France in 2025?", JSONArray())!!
        // The planner is told to choose languages by where the evidence is; its (scripted) French query reaches search
        // as is.
        assertTrue(prompts.any { "Write the web searches" in it && it.contains(
            "Choose each query's language by where the evidence is") })
        assertTrue(searches.contains("taux TVA restauration France 2025"))
        val report = prompts.first { it.startsWith("Owner's request") }
        assertTrue("original-language quote", report.contains(frQuote))
        assertTrue("source tier", report.contains("tier: official"))
        assertTrue("possible duplication, origin not claimed",
            report.contains("identical wording also on") && report.contains("common origin not established"))
        assertTrue("same site", report.contains("same site as"))
        assertTrue("conflict reported", report.contains("possible conflict with"))
        assertTrue("unfamiliar script: the quote is verbatim, the learning's wording is not established",
            report.contains("this learning's wording is not in it"))
        assertTrue("a learning its quote does not contain was dropped",
            !report.contains("All restaurants are fully exempt"))
        // Nothing verifiable for the exemptions query: one narrower recovery in another direction, then it stops.
        assertTrue(prompts.any { it.contains("Nothing verifiable was found for: exceptions") })
        assertTrue(searches.contains("tva restauration bofip"))
        assertEquals("no endless recursion", 1, prompts.count { it.contains("Nothing verifiable was found") })
        // The final answer goes through the production verification: the English sentence cited to a French quote is
        // not established until the assessment reads them together; then it is supported, with that basis.
        val sources = AnswerSourceFlow().sessionSources(answer.toolResults)
        fun first() = (AnswerVerification.assemble(answer.text, answer.toolResults,
            sources) as ChatAnswerAssembler.Outcome.Verified).result.segments.first()
        assertEquals("support_not_established", first().reason)
        val before = model.calls
        assertEquals(1, SemanticJudge.assess(model, answer.text, answer.toolResults))
        assertEquals(before + 1, model.calls)
        assertEquals(Status.SUPPORTED, first().status)
        assertEquals("semantic_assessment", first().basis)
        println("C5-PERF deep research scripted run: provider calls=${model.calls}, searches=${searches.size}, reads=${answer.toolResults.count { it.name == "read_web_page" }}")
    }
}
