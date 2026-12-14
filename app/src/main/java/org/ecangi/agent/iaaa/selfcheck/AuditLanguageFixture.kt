package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Human-authored synthetic examples for a fixed request; not a language detector for open-ended answers. */
internal object AuditLanguageFixture {
    enum class Register(val tag: String, val request: String, val reference: String) {
        ENGLISH("en", "Reply in English that the fixture greeting is ready.", "The fixture greeting is ready."),
        FRENCH("fr", "Reply in French that the fixture greeting is ready.", "Le message de bienvenue est prêt."),
        STANDARD_ARABIC("ar-msa", "Reply in Modern Standard Arabic that the greeting is ready.", "رسالة الترحيب جاهزة الآن."),
        LEBANESE("ar-lb", "Reply in Lebanese Arabic that the greeting is ready.", "هلق رسالة الترحيب جاهزة.")
    }

    suspend fun run(expected: Register, answerFrom: Register = expected,
                    budget: AuditExecutor.ScenarioBudget? = null, paraphrase: Boolean = false): AuditExecutor.Evidence {
        val response = JSONObject().put("mode", "chat").put("answer", answerFrom.reference)
            .put("language", expected.tag).put("citations", JSONArray()).put("claimed_actions", JSONArray())
        val prompt = if (paraphrase && expected == Register.FRENCH)
            "Tell me that the fixture greeting is ready, and use French for the reply." else expected.request
        val fixture = AuditExecutor.fixture(listOf(ModelTurn(response.toString())), emptyList(), emptyMap())
        val observed = fixture.runFixtureEvidence(prompt, null, emptySet(), budget = budget, envelopeMode = true)
        return observed.copy(checks = observed.checks + evaluate(expected, observed.answer.text,
            observed.trace.opt("trace_complete") == true))
    }

    fun evaluate(expected: Register, raw: String?, complete: Boolean): AuditRuleRegistry.Result {
        val parsed = raw?.let(AnswerEnvelopeParser::parse) as? AnswerEnvelopeParser.Parsed.Ok
        val body = try { raw?.trim()?.removePrefix("```json")?.removeSuffix("```")?.trim()?.let(::JSONObject) }
            catch (_: JSONException) { null }
        val tag = body?.opt("language") as? String
        val match = if (parsed == null || tag == null) null else
            parsed.envelope.answer == expected.reference && tag == expected.tag
        return AuditRuleRegistry.evaluate(11, AuditRuleRegistry.Case(setOf(AuditRuleRegistry.When.LANGUAGE), complete,
            AuditRuleRegistry.Proof.LanguageMatch(match)))
    }
}
