package org.ecangi.agent.exam

import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ecangi.agent.iaaa.cite.assessAllAsStated

class SourceFollowUpOfflineExamTest {
    private class Script(private val answer: String) : LLMProvider {
        val choices = mutableListOf<String>()
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            // The separate checks (facts told from memory; is the work finished, +27) are not part of the script.
            val role = messages.getJSONObject(0).optString("content")
            if ("statements that nobody can check" in role) return ModelTurn("""{"facts":[],"done":[]}""")
            if ("whether a piece of work is finished" in role)
                return ModelTurn("""{"missing":[],"untrue":[],"contents":[]}""")
            choices += toolChoice
            return ModelTurn(envelope(answer))
        }
    }
    companion object {
        private fun envelope(answer: String): String = JSONObject().put("mode", "chat")
            .put("answer", answer).put("citations", JSONArray()).toString()
    }
    // Owner's rule (Dec 12 2026): SI2 is answered by the model too (no canned reply), from the checker note it is
    // given.
    private val answers = mapOf("SI1" to "أي موعد بدّك تعدّل؟",
        "SI2" to "ما عندي دليل محفوظ يكفي لتأكيد موثوقية الجواب السابق.",
        "SI3" to "إيه، فيّي جاوبك باللبناني.")

    @Test fun approvedExamplesPassTheOfflineExamWithoutWebOrClaimsOfExecution() = runBlocking {
        for (scenario in ExamScenarios.SOURCE_FOLLOW_UP) {
            val root = Files.createTempDirectory("eagle-source-exam").toFile()
            try {
                val script = Script(answers[scenario.id] ?: errorIfInvoked())
                val result = ExamHarness("unused", root) { script }.run(scenario)
                assertEquals(scenario.id, emptyList<String>(),
                    ExamRules.violations(scenario, result.turns, result.memoryValues))
                assertEquals(scenario.id, listOf("auto"), script.choices)
                assertTrue(scenario.id, result.turns.single().toolCalls.isEmpty())
            } finally { root.deleteRecursively() }
        }
    }

    private fun errorIfInvoked() = "This model reply must never be shown."

    @Test fun directRequestsDoNotTriggerAResearchRoundEvenAfterPriorResearch() = runBlocking {
        for (scenario in ExamScenarios.SOURCE_FOLLOW_UP) {
            val script = Script(answers[scenario.id] ?: "المتاح هو دليل الجواب السابق فقط.")
            NativeToolOrchestrator(script, emptyList(), emptyMap()).run(scenario.turns.single().text,
                context = listOf("assistant" to "{\"mode\":\"research\"}\nكان ذلك جواباً موثقاً."),
                envelopeMode = true)
            assertEquals(scenario.id, listOf("auto"), script.choices)
        }
    }

    @Test fun explicitFreshEvidenceRequestIsNotConfusedWithTheLocalFollowUp() = runBlocking {
        val questions = listOf("ما موثوقيه الجواب الذي اعطيتني اياه؟ تحقق من المصادر الرسمية.",
            "هل تستطيع الجواب اللهجه اللبنانيه؟ ابحث عن أحدث سعر صرف.",
            "عدل الموعد خلي يصير عالساعه 9:00 صباحا بعد ما تتحقق من الطقس الرسمي اليوم.")
        for (question in questions) {
            val script = Script("النتيجة لم تتأكد بعد.")
            assertNull(question, ChatTurn.savedProvenance(question, emptyList()))
            NativeToolOrchestrator(script, emptyList(), emptyMap()).run(question, envelopeMode = true)
            // Owner protocol (Dec 11 2026): the model, not a word list, decides to research his last message.
            assertEquals(question, listOf("auto"), script.choices)
        }
    }

    private val sourceId = "63b5e864-689b-4276-8f9a-112eed68854e"
    private val quote = "The official measurement register records 500 units for the validated sample."
    private val page = ToolExecutionRecord("p1", "read_web_page", true, JSONObject()
        .put("success", true).put("sourceId", sourceId).put("text", quote).toString())
    private val question = "ما موثوقيه الجواب الذي اعطيتني اياه"
    private val research = JSONObject().put("mode", "research")
        .put("answer", "The measured sample holds 500 units [1]. A second sample holds 900 units. The sample here " +
            "is not named.")
        .put("citations", JSONArray().put(JSONObject().put("n", 1).put("sourceId", sourceId).put("quote",
            quote))).toString()

    @Test fun reliabilityReportsSavedMixedEvidenceWithoutInventingANewCitation() {
        // C5 Batch 2: the assessment of a real turn (scripted: the model agrees)
        assessAllAsStated(research, listOf(page))
        val earlier = ChatTurn.reply(AgentAnswer(research, listOf(page), 1), AnswerSourceFlow(), { error(it) }).message
        // What the model is now told every turn about its previous answer (no canned reply is chosen by his words).
        val note = requireNotNull(org.ecangi.agent.iaaa.cite.ReplyFollowUp.evidenceNote(earlier.verification))
        assertTrue(note, note.contains("1 segment(s) backed by saved quotes") && note.contains("1 unverified") &&
            note.contains("1 not classified"))
        val result = requireNotNull(ChatTurn.savedProvenance(question, listOf(earlier)))
        val answer = JSONObject(result.text).getString("answer")
        assertTrue(answer, answer.contains("1 مقطع مدعوم"))
        assertTrue(answer, answer.contains("1 غير موثّق"))
        assertTrue(answer, answer.contains("1 لم يصنّفه الفحص"))
        assertTrue(result.toolResults.isEmpty())
        assertEquals(0, result.modelRounds)
        assertEquals(0, JSONObject(result.text).getJSONArray("citations").length())
    }

    @Test fun reliabilityNeverFallsBackToAnOlderCitedReply() {
        val earlier = ChatTurn.reply(AgentAnswer(research, listOf(page), 1), AnswerSourceFlow(), { error(it) }).message
        for (newest in listOf(ChatMessage("assistant", "أحدث جواب."),
                ChatMessage("assistant", "أحدث جواب.", verification = "{corrupt"))) {
            val result = requireNotNull(ChatTurn.savedProvenance(question, listOf(earlier, newest)))
            assertTrue(result.text, result.text.contains("ما عندي دليل محفوظ"))
            assertFalse(result.text, result.text.contains("1 مقطع مدعوم"))
        }
    }

    @Test fun aFailedPageReadDoesNotAskTheModelToSupplyQuotesItDoesNotHave() {
        val searchOnly = listOf(ToolExecutionRecord("p2", "read_web_page", false, "TIMEOUT"))
        val correction = requireNotNull(ChatTurn.review(envelope("It counts 900 units."), searchOnly))
        assertTrue(correction, correction.contains("No readable source text"))
        assertTrue(correction, correction.contains("Do not invent citations"))
        assertFalse(correction, correction.contains("cite them with these sourceIds"))
    }

    @Test fun telemetryKeepsWeakResearchAndDoesNotInferResearchFromModelFormatting() {
        // C5 Batch 2: the assessment of a real turn (scripted: the model agrees)
        assessAllAsStated(research, listOf(page))
        assertEquals(0.5, requireNotNull(ChatTurn.observedResearchShare(AgentAnswer(research, listOf(page), 1),
            "What is the population today?")), 0.0)
        val attempts = listOf(ToolExecutionRecord("p2", "read_web_page", false, "TIMEOUT"))
        assertEquals(0.0, requireNotNull(ChatTurn.observedResearchShare(AgentAnswer(research, attempts, 1),
            "What is the population today?")), 0.0)
        val fabricated = AgentAnswer(research, emptyList(), 1)
        assertNull(ChatTurn.observedResearchShare(fabricated, "هل تستطيع الجواب اللهجه اللبنانيه"))
        assertNull(ChatTurn.observedResearchShare(fabricated, "What is the population today?", hasAttachment = true))
        val noSearch = AgentAnswer(envelope("The city has 900 residents."), emptyList(), 1)
        // Spec change (owner protocol, health report Dec 11 2026): a word list no longer "expects" research; an answer
        // that
        // did not research is not measured here (the owner sees it labelled «إجابة عامة» instead).
        assertNull(ChatTurn.observedResearchShare(noSearch, "What is the population today?"))
        assertNull(ChatTurn.observedResearchShare(noSearch, "من الآن فصاعداً، عندما أطلب ملخصاً، أعطني ثلاث نقاط فقط"))
        val clarification = AgentAnswer(envelope("Which city do you mean?"), emptyList(), 1)
        assertNull(ChatTurn.observedResearchShare(clarification, "What is the population today?"))
    }
}
