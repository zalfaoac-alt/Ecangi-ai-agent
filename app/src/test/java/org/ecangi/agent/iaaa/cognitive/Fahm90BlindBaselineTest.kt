package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.cite.EvidenceScope
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.governance.ActionGate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Capture production outputs independently of the acceptance key. No provider, Android writes, or external tools. */
class Fahm90BlindBaselineTest {
    @Test fun captureFrozenCasesTwiceWithoutLoadingAnOracle() {
        val raw = requireNotNull(javaClass.getResourceAsStream("/fahm90-inputs.jsonl")).use { it.readBytes() }
        val sha = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
        val cases = raw.toString(Charsets.UTF_8).lineSequence().filter { it.isNotBlank() }.map(::JSONObject).toList()
        assertEquals(90, cases.size)
        assertEquals(90, cases.map { it.getString("id") }.toSet().size)
        assertEquals(mapOf("ar" to 18, "lb" to 18, "arabizi" to 18, "en" to 18, "fr" to 18),
            cases.groupingBy { it.getString("language") }.eachCount())
        val first = cases.map { observe(it).toString() }
        val second = cases.asReversed().map { observe(it).toString() }.asReversed()
        assertEquals("Order-dependent production result", first, second)
        val outputDirectory = System.getenv("EAGLE_FAHM_RESULTS") ?: return
        val out = File(outputDirectory, "baseline.jsonl")
        assertTrue(out.parentFile.isDirectory || out.parentFile.mkdirs())
        out.writeText(first.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
        File(out.parentFile, "summary.txt").writeText("case_count=90\npasses_over_suite=2\ninput_sha256=$sha\n")
    }

    private fun observe(row: JSONObject): JSONObject {
        val id = row.getString("id")
        val request = row.getString("request")
        val attachment = row.optJSONObject("attachment")
        val historyData = row.getJSONArray("context_turns")
        val history = (0 until historyData.length()).map {
            historyData.getJSONObject(it).let { h -> h.getString("role") to h.getString("text") }
        }
        val previousOwner = history.lastOrNull { it.first == "user" }?.second.orEmpty()
        // Use the production envelope; synthetic evidence takes the place of attachment I/O.
        val framed = attachment?.getString("name")?.takeUnless {
            AttachmentRequest.decide(request, it) == AttachmentRequest.Decision.IGNORE
        }?.let { name -> ActionPolicy.attachmentPrompt(request, name, requireNotNull(attachment).getString("fixture_text")) }
            ?: request
        val selected = ActionPolicy.attachmentName(framed)
        val extracted = ActionPolicy.userQuestion(framed)
        val scope = EvidenceScope.resolve(extracted)
        val applied = TurnUnderstanding.resolvePrompt(extracted, selected != null, history, scope, selected)
        val fullScope = EvidenceScope.resolve(request)
        val intact = TurnUnderstanding.resolvePrompt(request, selected != null, history, fullScope, selected)
        val factData = row.getJSONObject("confirmed_memory")
        val confirmed = factData.keys().asSequence().sorted().mapNotNull { k ->
            if (factData.isNull(k)) null
            else FactStore.Fact("synthetic-$k", factData.getString(k), FactStore.Kind.PROFILE, 0, 0, slot = k)
        }.toList()
        val brief = TurnBrief.of(extracted, confirmed)
        val presentGate = ActionGate.decide(ActionGate.Request("compose_message", extracted, previousOwner,
            attended = true, stopped = false))
        val unattendedGate = ActionGate.decide(ActionGate.Request("compose_message", extracted, previousOwner,
            attended = false, stopped = false))
        return JSONObject().put("id", id).put("language", row.getString("language"))
            .put("has_attachment", attachment != null).put("prior_research_detected", TurnUnderstanding.previousWasResearch(history))
            .put("extracted_question", extracted).put("owner_text_preserved", extracted == request)
            .put("actual", plan(applied, scope)).put("intact_question_counterfactual", plan(intact, fullScope))
            .put("brief_register", brief.register.name).put("brief_refers_back", brief.refersBack)
            .put("memory_contradictions", JSONArray(brief.contradictions.map {
                JSONObject().put("current", it.said).put("stored", it.stored)
            }))
            .put("attended_compose_module_gate", JSONObject().put("allowed", presentGate.allowed).put("code", presentGate.code))
            .put("unattended_compose_module_gate", JSONObject().put("allowed", unattendedGate.allowed).put("code", unattendedGate.code))
    }

    private fun plan(p: TurnUnderstanding.Plan, scope: EvidenceScope) = JSONObject()
        .put("route", p.route.name).put("orchestrator_route", p.orchestratorRoute().name)
        .put("intent", p.intent.name).put("context", p.context.name).put("context_hints", JSONArray(p.effectiveContexts.map { it.name }.sorted()))
        .put("contradiction_signal", p.contradiction).put("scope", scope.name)
        .put("structured_goals", JSONArray(p.goals.map { goal -> JSONObject().put("intent", goal.intent.name)
            .put("route", goal.route.name).put("owner_clause", goal.ownerClause).put("after_previous", goal.afterPrevious)
            .put("tools", JSONArray(goal.tools)).put("depends_on", JSONArray(goal.dependsOn.sorted())).put("requires_approval_before_offer", goal.requiresApprovalBeforeOffer) }))
        .put("deferred_tools", JSONArray(p.deferredTools.sorted()))
        .put("raw_tool_hints", JSONArray(p.tools))
        .put("scope_allowed_tool_hints", JSONArray(p.tools.filter(scope::permits)))
}
