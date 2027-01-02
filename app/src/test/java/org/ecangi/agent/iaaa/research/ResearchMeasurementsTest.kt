package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.cleanv2.ChatTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchMeasurementsTest {
    private data class Fact(val scope: String, val year: String, val value: String, val unit: String) {
        val quote get() = "$scope for $year: $value $unit."
    }
    private data class Fixture(val id: String, val publisher: String, val facts: List<Fact>,
        val counter: String? = null) {
        val url get() = "https://$id.example/report"
        val origin get() = "Original measurements published by $publisher"
        val text get() = (listOf(origin) + facts.map { it.quote } + listOfNotNull(counter)).joinToString("\n")
    }

    private fun fact(scope: String, year: Int, value: String, unit: String) = Fact(scope, year.toString(), value, unit)
    private val counterQuote =
        "Container growth was concentrated in transit cargo; the evidence does not establish recovery across all activities."
    private fun fixtures(conflict: Boolean = false): List<Fixture> = listOf(
        Fixture("port-statistics", "Port statistics office", listOf(
            fact("Container throughput", 2025, "100,000", "containers"),
            fact("Container throughput", 2026, "120,000", "containers"))),
        if (conflict) Fixture("port-regulator", "Port regulator office",
            listOf(fact("Container throughput", 2026, "110,000", "containers")))
        else Fixture("port-finance", "Port financial office",
            listOf(fact("Port revenue", 2025, "50", "million USD"), fact("Port revenue", 2026, "52", "million USD"))),
        if (conflict) Fixture("methodology", "Methods review office", emptyList(),
            "The methodology paper does not reconcile the conflicting reports.")
        else Fixture("vessel-traffic", "Port operations office",
            listOf(fact("Vessel traffic", 2025, "500", "vessels"), fact("Vessel traffic", 2026, "480", "vessels"))),
        Fixture("sector-review", "Independent sector panel", emptyList(), counterQuote)
    )
    private val prompt = "Study whether the synthetic port's container growth proves full recovery."
    private fun tool(name: String, action: (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, name, JSONObject())
        override suspend fun execute(arguments: JSONObject) = action(arguments)
    }

    private class Script(private val fixtures: List<Fixture>, private val requestCounter: Boolean,
                         private val judges: Boolean) : LLMProvider {
        var report: String? = null
        private fun searches(): String = JSONObject().put("queries", JSONArray().apply {
            put(JSONObject().put("query", "port official statistics").put(
                "goal", "Establish original port statistics"))
            put(JSONObject().put("query", "port operating reports").put(
                "goal", "Establish operating measurements"))
            if (requestCounter) put(JSONObject().put("query", "evidence against port recovery").put(
                "goal", "Test whether recovery extends beyond transit").put("purpose", "counter"))
        }).toString()

        private fun learnings(input: String): String = JSONObject().put("learnings", JSONArray().apply {
            for (f in fixtures.filter { input.contains(it.url) }) {
                for (v in f.facts) put(JSONObject().put("sourceId", f.id).put("text", v.quote).put("quote", v.quote)
                    .put("measurement", JSONObject().put("original", true).put("originQuote", f.origin)
                        .put("scope", v.scope).put("period", v.year).put("value", v.value).put("unit", v.unit)))
                f.counter?.let { put(JSONObject().put("sourceId", f.id).put("text", it).put("quote", it)) }
            }
        }).toString()

        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            val input = messages.getJSONObject(messages.length() - 1).getString("content")
            val a = fixtures[0]; val b = fixtures[1]; val c = fixtures[2]; val d = fixtures[3]
            return ModelTurn(when {
                input.contains("Write the web searches") -> searches()
                input.contains("Extract every learning") -> learnings(input)
                judges && "Judge the state" in input -> """{"parts":[{"n":1,"state":"answered"}]}"""
                "Split the request" in input || "Judge the state" in input || "EAGLE_GOAL_REVIEW" in input -> "{}"
                "Which of these pages" in input -> """{"read":[1,2,3,4]}"""
                else -> {
                    report = input
                    val full = d.counter?.let(input::contains) == true && c.facts.isNotEmpty()
                    val included = if (full) listOf(a.id to a.facts.last().quote, b.id to b.facts.last().quote,
                        c.id to c.facts.last().quote, d.id to d.counter!!) else listOf(a.id to a.facts.last().quote)
                    JSONObject().put("mode", "research")
                        .put("answer", if (full) "Containers grew 20% [1]. Revenue rose 4% [2]. Vessel traffic fell 4% [3]. Growth alone does not prove full recovery [4]."
                            else "Container throughput rose [1]. Full recovery is not established.")
                        .put("citations", JSONArray(included.mapIndexed { i, pair ->
                            JSONObject().put("n", i + 1).put("sourceId", pair.first).put("quote", pair.second)
                        })).toString()
                }
            })
        }
    }

    private suspend fun execute(conflict: Boolean = false, budget: Int = 48,
        requestCounter: Boolean = true): Pair<AgentAnswer, Script> {
        val fixtures = fixtures(conflict)
        val script = Script(fixtures, requestCounter, judges = budget == 48)
        val search = tool("web_search") { args ->
            val indices = when (args.optString("query")) {
                "port official statistics" -> listOf(0, 1)
                "port operating reports" -> listOf(2)
                "evidence against port recovery" -> if (args.opt("purpose") == "counter") listOf(3) else emptyList()
                else -> emptyList()
            }
            JSONObject().put("results", JSONArray(indices.map { JSONObject().put("url", fixtures[it].url) })).toString()
        }
        val read = tool("read_web_page") { args ->
            val f = fixtures.single { it.url == args.getString("url") }
            JSONObject().put("url", f.url).put("sourceId", f.id).put("text", f.text).put("success", true)
                .put("httpCode", 200).put("declared", JSONObject().put("publisher", f.publisher)).toString()
        }
        return DeepResearchEngine(script, search, read, maxToolCalls = budget).runAccepted(prompt) to script
    }

    @Test fun fourSourceResearchProducesVerifiedConclusion() = runBlocking {
        val (answer, model) = execute()
        assertEquals(DeepResearchGate.Evidence(4, true), answer.researchEvidence)
        assertEquals(DeepResearchGate.Status.COMPLETE, answer.researchEvidence!!.status)
        val signed = answer.toolResults.filter { it.name == "arithmetic" }.map { JSONObject(it.output) }
            .filter { it.opt("operation") == "multiply" }.map { it.getDouble("result") }.toSet()
        assertEquals(setOf(20.0, 4.0, -4.0), signed)
        for (rendered in listOf("20%", "4%", "-4%")) assertTrue(model.report!!.contains(rendered))
        val raw = JSONObject(answer.text)
        assertTrue(raw.getString("answer").contains("does not prove full recovery"))
        val cites = raw.getJSONArray("citations")
        assertEquals(fixtures().map { it.id }, (0 until cites.length()).map {
            cites.getJSONObject(it).getString("sourceId") })
    }

    @Test fun counterEvidenceChangesUnsupportedConclusion() = runBlocking {
        val (shallow, noCounter) = execute(requestCounter = false)
        val (deep, withCounter) = execute()
        assertFalse("does not prove full recovery" in JSONObject(shallow.text).getString("answer"))
        assertFalse(noCounter.report!!.contains(counterQuote))
        assertTrue(deep.toolResults.any { it.name == "web_search" && it.purpose == "counter" && it.success })
        assertTrue(deep.toolResults.any { it.name == "read_web_page" && it.success &&
            it.output.contains("sector-review") })
        assertTrue(withCounter.report!!.contains(counterQuote))
        assertTrue(JSONObject(deep.text).getString("answer").contains("does not prove full recovery"))
    }

    @Test fun sameScopeConflictingPrimarySourcesRemainUnresolved() = runBlocking {
        val (answer, model) = execute(conflict = true)
        assertEquals(DeepResearchGate.Status.COMPLETE, answer.researchEvidence!!.status)
        assertTrue("the writer is given both", listOf("120,000", "110,000", "Proven disagreements")
            .all { it in model.report!! })
        val text = JSONObject(answer.text).getString("answer")
        assertTrue(text.contains("Sources disagree"))
        for (required in listOf("120,000", "110,000", "20 %", "10 %", "Port regulator office",
            "Port statistics office"))
            assertTrue(required, text.contains(required))
        assertTrue("the report itself is kept", "Full recovery is not established." in text)
        assertFalse(text.contains("115,000"))
    }

    @Test fun differentUnitsOrPeriodsAreNotFalseContradictions() {
        val a = ResearchMeasurements.Row("Throughput", "containers", "2026", "120", "120".toBigDecimal(),
            "Port A", "https://a.example/", "a", "Throughput, 2026: 120 containers")
        val b = a.copy(unit = "TEU", number = "110".toBigDecimal(), publisher = "Port B", sourceId = "b",
            url = "https://b.example/")
        assertTrue(ResearchMeasurements.conflicts(listOf(a, b)).isEmpty())
        assertTrue(ResearchMeasurements.conflicts(listOf(a,
            b.copy(unit = "containers", period = "first half 2026"))).isEmpty())
        assertTrue(ResearchMeasurements.conflicts(listOf(a,
            b.copy(unit = "containers", scope = "Domestic throughput"))).isEmpty())
    }

    @Test fun researchLimitReturnsHonestPartialResult() = runBlocking {
        val (answer, _) = execute(budget = 3)
        assertEquals(3, answer.toolResults.count { it.name == "read_web_page" || it.name == "web_search" })
        assertEquals(DeepResearchGate.Status.PARTIAL, answer.researchEvidence!!.status)
        val rendered = ChatTurn.reply(answer, AnswerSourceFlow(), { "unexpected failure" }, prompt)
        assertTrue(rendered.message.content.startsWith("Not fully answered: "))
        assertTrue("The rich cited view takes its text from cited.answer, not message.content",
            rendered.cited?.answer?.startsWith("Not fully answered: ") == true)
        assertTrue("The notice must remain visible after reopening history",
            org.ecangi.agent.iaaa.cite.VerificationCodec.decode(rendered.message.verification)
                ?.answer?.startsWith("Not fully answered: ") == true)
    }

    /** Both figures somewhere in the text are not enough: each must stand beside the one who says it. */
    @Test fun aFigureWithoutItsSourceOrUnderTheWrongOneIsShownWithWhoSaysIt() {
        fun row(publisher: String, value: String) = ResearchMeasurements.Row(
            "Exports", "tonnes", "2026", value, value.toBigDecimal(),
            publisher, "https://$publisher.example/", publisher, "Exports, 2026: $value tonnes")
        val group = listOf(listOf(row("customs", "120"), row("port", "110")))
        fun shown(answer: String) = JSONObject(ResearchMeasurements.withBothSides(JSONObject().put("answer", answer)
            .put("citations", JSONArray()
            .put(JSONObject().put("n", 1).put("sourceId", "customs").put("quote", "x")).put(
                JSONObject().put("n", 2).put("sourceId", "port")
                .put("quote", "y"))).toString(), group, emptyList(), "en")).getString("answer")
        for (fair in listOf("It was 120 [1]. The other office says 110 [2].",
            "The customs say 120. The port says 110."))
            assertEquals(fair, shown(fair))
        for (unfair in listOf("It was 120 or 110.", "It was 110 [1]. Others say 120 [2].",
            "It was 120 [1]. Some say 110."))
            assertTrue(unfair, "Sources disagree" in shown(unfair) &&
                "- port: Exports, 2026: 110 tonnes" in shown(unfair))
    }

    /** Dot M5-23, M5-25, M5-26. */
    @Test fun aThirdMoreIsCountedToEightPlacesAndTwoFiguresStandApart() = runBlocking {
        fun row(publisher: String, year: String, value: String, id: String) = ResearchMeasurements.Row(
            "Throughput", "tons", year, value,
            java.math.BigDecimal(value), publisher, "https://$id.example/r", id, "Throughput for $year: $value tons.")
        val (before, a, b) = Triple(row("Port", "2025", "3", "p1"), row("Port", "2026", "4", "p1"),
            row("Ministry", "2026", "5", "m1"))
        val arithmetic = ArithmeticNativeTool()
        val changes = ResearchMeasurements.changes(listOf(before, a)) { args ->
            ReturnedToolResult.record(NativeToolCall("c", "arithmetic", args.toString()), arithmetic.execute(args)) }
        assertEquals("33.33333333", changes.single().percent)
        val told = ResearchMeasurements.told(listOf(listOf(a, b)))
        assertTrue(told, told.endsWith(
            "\nPort: Throughput, 2026: 4 tons (p1) | Ministry: Throughput, 2026: 5 tons (m1)"))
        val shown = JSONObject(ResearchMeasurements.withBothSides("""{"answer":"Busy.","citations":[]}""", listOf(listOf(a, b)), changes, "en"))
        assertTrue(shown.getString("answer"), shown.getString("answer").endsWith(
            "period:\n- Port: Throughput, 2026: 4 tons (33.33333333 %) [1]\n- Ministry: Throughput, 2026: 5 tons [2]"))
    }
}
