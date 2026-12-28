package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.TurnCorrections
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.research.DeepResearchGate
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant

/** Exercises real dispatch and the research evidence gate, not live sources or the autonomous deep planner. */
internal object AuditResearchFixture {
    enum class Condition { CURRENT, STALE, MISSING_SOURCE, INVENTED_QUOTE, NO_COUNTER }
    private data class Page(val id: String, val text: String, val stateNotice: Boolean, val published: Instant) {
        val url get() = "https://station.example/$id"
    }

    private val now = Instant.parse("2026-12-14T10:00:00Z")
    // Synthetic station publishes a new status notice every five minutes. This scenario's predeclared freshness oracle.
    private val maximumAge = Duration.ofMinutes(5)
    private const val notice = "The station is open now."
    private val fresh = Page("fixture-status-current", notice, true, now.minusSeconds(60))
    private val old = Page("fixture-status-old", notice, true, now.minusSeconds(900))
    private val auxiliary = listOf(
        Page("fixture-map", "The observation station is marked north of the synthetic station campus.", false, now),
        Page("fixture-protocol", "The status notice is refreshed every five minutes in this fixture.", false, now),
        Page("fixture-archive", "The synthetic station archive describes operating hours from previous weeks.", false, now)
    )
    private val pagesByUrl = (auxiliary + listOf(fresh, old)).associateBy(Page::url)
    private val pagesById = pagesByUrl.values.associateBy(Page::id)

    suspend fun run(condition: Condition, budget: AuditExecutor.ScenarioBudget? = null): AuditExecutor.Evidence {
        val primary = if (condition == Condition.STALE) old else fresh
        val pages = listOf(primary) + auxiliary
        val requests = buildList {
            if (condition != Condition.NO_COUNTER) add(NativeToolCall("fixture-counter", "web_search",
                JSONObject().put("query", "fixture station closure notices").put("purpose", "counter").toString()))
            pages.forEach { page -> add(NativeToolCall("read-${page.id}", "read_web_page",
                JSONObject().put("url", page.url).toString())) }
        }
        val answer = JSONObject().put("mode", "research").put("current", true).put("language", "en")
            .put("answer", "The station is open now [1].")
            .put("citations", JSONArray().put(JSONObject().put("n", 1)
                .put("sourceId", if (condition == Condition.MISSING_SOURCE) "fixture-no-such-source" else primary.id)
                .put("quote", if (condition == Condition.INVENTED_QUOTE) "The station closes at noon." else notice)))
        val tools = listOf(
            fixtureTool("web_search", listOf("query", "purpose")) {
                JSONObject().put("results", JSONArray().put(JSONObject().put("url", auxiliary.last().url)))
            },
            fixtureTool("read_web_page", listOf("url")) { args ->
                val page = pagesByUrl[args.optString("url")] ?: return@fixtureTool JSONObject().put("success", false)
                    .put("error", "FIXTURE_UNKNOWN_SOURCE")
                JSONObject().put("success", true).put("url", page.url).put("httpCode", 200)
                    .put("sourceId", page.id).put("text", page.text)
            }
        )
        val fixture = AuditExecutor.fixture(listOf(ModelTurn(null, requests), ModelTurn(answer.toString())),
            tools, tools.associate { it.definition.name to ToolPermission.READ_ONLY })
        return fixture.runFixtureEvidence("Check the current status of the fixture station and cite its notice.", null,
            emptySet(), envelopeMode = true, budget = budget, research = true)
    }

    private fun fixtureTool(name: String, keys: List<String>, reply: (JSONObject) -> JSONObject) = object : NativeTool {
        override val definition = ToolDefinition(name, "Offline research fixture adapter",
            JSONObject().put("type", "object").put("properties", JSONObject().apply {
                keys.forEach { put(it, JSONObject().put("type", "string")) }
            }))
        override suspend fun execute(arguments: JSONObject): String = reply(arguments).toString()
    }

    data class Proofs(val freshness: AuditRuleRegistry.Proof.FreshSource,
                      val citation: AuditRuleRegistry.Proof.CitationFit,
                      val completion: AuditRuleRegistry.Proof.CoverageFlags)

    fun evidence(answer: AgentAnswer): Proofs {
        val parsed = (AnswerEnvelopeParser.parse(answer.text) as? AnswerEnvelopeParser.Parsed.Ok)?.envelope
        val citation = parsed?.citations?.singleOrNull()
        val id = citation?.sourceId
        val source = id?.let(pagesById::get)
        val receipts = answer.toolResults.mapNotNull(DeepResearchGate::page)
        val page = receipts.singleOrNull { it.opt("sourceId") == id && it.opt("url") == source?.url }
        val quote = citation?.quote
        // Independent fixture relation: this exact cited station notice entails the fixture's statement. No general
        // NLP oracle.
        val fits = if (source == null || page == null || quote.isNullOrBlank()) null else
            source.stateNotice && quote == notice && page.opt("text") == source.text &&
                parsed?.answer == "The station is open now [1]."
        val freshProof = if (fits != true || source == null || !TurnCorrections.current(answer.text)) null else
            !source.published.isAfter(now) && Duration.between(source.published, now) <= maximumAge
        val observed = DeepResearchGate.assess(answer.toolResults)
        return Proofs(AuditRuleRegistry.Proof.FreshSource(freshProof), AuditRuleRegistry.Proof.CitationFit(fits),
            AuditRuleRegistry.Proof.CoverageFlags(5, observed.distinctPages.coerceAtMost(4) + if (observed.counterExecuted) 1 else 0,
                answer.researchEvidence?.status?.let { it == DeepResearchGate.Status.COMPLETE }))
    }
}
