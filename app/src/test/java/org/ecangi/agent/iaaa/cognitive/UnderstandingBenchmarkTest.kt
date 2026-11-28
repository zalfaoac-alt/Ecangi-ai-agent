package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.cite.ResearchNeed
import org.ecangi.agent.iaaa.cite.TranslationRequest
import org.ecangi.agent.iaaa.cognitive.UnderstandingHeldOut.Case
import org.ecangi.agent.iaaa.cognitive.UnderstandingHeldOut.Context
import org.ecangi.agent.iaaa.cognitive.UnderstandingHeldOut.Intent
import org.ecangi.agent.iaaa.cognitive.UnderstandingHeldOut.Route
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.junit.Assert.assertEquals
import org.junit.Test

/** Score the local routing, tool guidance and context signals without giving an LLM the answer key. */
class UnderstandingBenchmarkTest {
    private data class Observation(
        val intent: Intent,
        val route: Route,
        val tools: List<String>,
        val context: Context,
        val contradiction: Boolean
    )

    @Test fun scoreFixedHeldOutCases() {
        val cases = UnderstandingHeldOut.cases
        assertEquals(75, cases.size)
        assertEquals(75, cases.map { it.id }.distinct().size)
        val counts = linkedMapOf<String, Pair<Int, Int>>()
        fun score(category: String, pass: Boolean) {
            val (correct, tested) = counts[category] ?: (0 to 0)
            counts[category] = (correct + if (pass) 1 else 0) to (tested + 1)
        }
        for (case in cases) {
            val actual = observe(case)
            score("intent", actual.intent == case.intent)
            score("route", actual.route == case.route)
            score("ordered_tools", actual.tools == case.tools)
            if (case.context != Context.NONE) score("context", actual.context == case.context)
            if (case.contradiction != null) score("contradictions", actual.contradiction == case.contradiction)
            println("\${case.id} \${case.register}: intent=\${actual.intent}, route=\${actual.route}, " +
                "tools=\${actual.tools.joinToString(",")}, context=\${actual.context}, contradiction=\${actual.contradiction}")
        }
        counts.forEach { (metric, count) -> println("UNDERSTANDING_BENCHMARK $metric \${count.first}/\${count.second}") }
    }

    private fun observe(case: Case): Observation {
        val question = case.question
        val facts = facts(case)
        val brief = TurnBrief.of(question, facts)
        val asked = phoneTools(question)
        val route = when (ResearchNeed.route(question, false, false)) {
            ResearchNeed.Route.CLARIFY -> Route.CLARIFY
            ResearchNeed.Route.RESEARCH_STRONG, ResearchNeed.Route.RESEARCH_WEAK -> Route.RESEARCH
            else -> if (asked.isEmpty()) Route.ANSWER else Route.ACT
        }
        val intent = when {
            brief.contradictions.isNotEmpty() -> Intent.CORRECT
            brief.refersBack -> Intent.FOLLOW_UP
            TranslationRequest.isRequest(question) -> Intent.TRANSLATE
            route == Route.ACT -> Intent.PHONE
            route == Route.RESEARCH -> Intent.FACT
            else -> Intent.UNKNOWN
        }
        // The legacy research correction names the search/read pair. Other tool order is model-selected.
        val tools = if (route == Route.RESEARCH) listOf("web_search", "read_web_page") else emptyList()
        val context = when {
            brief.refersBack && earlier(case).isNotEmpty() -> Context.EARLIER
            DeepMemory.select(question, facts).first.any { it.slot == "residence" } -> Context.SAVED
            else -> Context.NONE
        }
        return Observation(intent, route, tools, context, brief.contradictions.isNotEmpty())
    }

    private fun phoneTools(question: String): List<String> =
        listOf("set_alarm", "set_timer", "compose_message").filter {
            PhoneIntents.ownerAsked(it, PhoneIntents.Owner(question))
        } + listOfNotNull("find_nearby".takeIf { PhoneIntents.asksNearMe(question) })

    private fun facts(case: Case): List<FactStore.Fact> {
        if (case.context != Context.SAVED && case.contradiction == null) return emptyList()
        val residence = when (case.register) {
            TurnBrief.Register.MSA, TurnBrief.Register.LEBANESE -> "يسكن في جونيه"
            TurnBrief.Register.FRENCH -> "Habite à Jounieh"
            else -> "Lives in Jounieh"
        }
        return listOf(
            FactStore.Fact("home", residence, FactStore.Kind.PROFILE, 1, 1, slot = "residence"),
            FactStore.Fact("archive", "Past home: Aaley", FactStore.Kind.PROFILE, 1, 1, trashed = true, slot = "residence")
        )
    }

    private fun earlier(case: Case): List<Pair<String, String>> =
        if (case.context == Context.EARLIER) listOf(
            "user" to "There are two ways to insulate the roof. Explain the first.",
            "assistant" to "The first option is mineral wool. The second option on your list is cellulose."
        ) else emptyList()
}
