package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.execution.ResearchStep
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Synthetic fixtures only: no user messages or persisted source pages. */
class ModelResponseFixturesTest {
    private val id = "123e4567-e89b-12d3-a456-426614174000"
    private val quote = "The renewable system reduced energy use over five years."
    private val sources = mapOf(id to "Synthetic research report: " + quote)
    private val flow = AnswerSourceFlow()

    private fun claim(text: String, quotation: String? = quote): String =
        JSONArray().put(JSONObject().put("text", text)
            .put("quote", quotation ?: JSONObject.NULL).put("sourceId", id)).toString()

    private fun rejected(raw: String, reason: String, evidence: Map<String, String> = sources) {
        val result = flow.verifyClaims(raw, evidence)
        assertNull(result.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: $reason)", result.displayText)
        assertFalse(result.displayText.contains(quote))
        assertFalse(result.displayText.contains("Synthetic research report"))
    }

    @Test fun validJsonAccepted() {
        val result = flow.verifyClaims(claim(quote), sources)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, result.lines!!.single().status)
        assertEquals(quote, result.displayText)
    }

    @Test fun fencedJsonAccepted() {
        val result = flow.verifyClaims("```json\n" + claim(quote) + "\n```", sources)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, result.lines!!.single().status)
    }

    @Test fun textOutsideJsonArrayAccepted() {
        val result = flow.verifyClaims("Before: " + claim(quote) + " After.", sources)
        assertEquals(quote, result.displayText)
        assertEquals(1, result.lines!!.size)
    }

    @Test fun quoteShorterThanTwentyRejected() {
        rejected(claim("Short.", "Short."), "quote_too_short", mapOf(id to "Short."))
    }

    @Test fun textNotContainingQuoteRejected() {
        rejected(claim("A different synthetic statement."), "text_not_quote")
    }

    @Test fun arabicHamzasTaMarbutaAndMarksNormalized() {
        val original = "إنَّ التربية المدرسية مهمة في هذه المدينة."
        val altered = "ان التربية المدرسيه مهمه في هذه المدينه."
        val raw = JSONArray().put(JSONObject().put("text", altered)
            .put("quote", original).put("sourceId", id)).toString()
        val result = flow.verifyClaims(raw, mapOf(id to original))
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, result.lines!!.single().status)
        assertEquals(original, result.lines!!.single().quote)
    }

    @Test fun additionalJsonKeysRejected() {
        val raw = JSONArray().put(JSONObject().put("text", quote).put("quote", quote)
            .put("sourceId", id).put("unapproved", "synthetic")).toString()
        rejected(raw, "json_parse_failed")
    }

    @Test fun emptyAnswerRejected() {
        rejected("", "json_parse_failed")
    }

    @Test fun malformedAnswerRejectedWithoutExposure() {
        val raw = "[{not-json: synthetic-private-text}]"
        rejected(raw, "json_parse_failed")
        assertFalse(flow.verifyClaims(raw, sources).displayText.contains("synthetic-private-text"))
    }

    @Test fun quoteNotFoundInSourceRejected() {
        rejected(claim(quote), "quote_not_found", mapOf(id to "Unrelated synthetic text."))
    }

    @Test fun aSecondFailureDoesNotCauseThirdAttempt() = runBlocking {
        var calls = 0
        val result = flow.verifyWithSingleRetry(claim("Unrelated statement."), sources,
            retry = { reason ->
                assertEquals("text_not_quote", reason)
                calls++
                claim("Small.", "Small.")
            })
        assertEquals(1, calls)
        assertEquals(1, result.retries)
        assertNull(result.result.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: quote_too_short)", result.result.displayText)
    }

    @Test fun successfulSecondAttemptIsDisplayed() = runBlocking {
        var calls = 0
        val result = flow.verifyWithSingleRetry(claim("Small.", "Small."),
            mapOf(id to "Small. " + quote), retry = { reason ->
                assertEquals("quote_too_short", reason)
                calls++
                claim(quote)
            })
        assertEquals(1, calls)
        assertEquals(quote, result.result.displayText)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, result.result.lines!!.single().status)
    }

    @Test fun validFirstAttemptDoesNotRetry() = runBlocking {
        val result = flow.verifyWithSingleRetry(claim(quote), sources,
            retry = { fail("Unexpected retry"); "" })
        assertEquals(0, result.retries)
        assertEquals(quote, result.result.displayText)
    }

    private fun scriptedAgent(second: String): Pair<NativeToolOrchestrator, () -> Int> {
        val reader = object : NativeTool {
            override val definition = ToolDefinition("read_web_page", "Synthetic reader",
                JSONObject("""{"type":"object"}"""))
            override suspend fun execute(arguments: JSONObject): String =
                JSONObject().put("success", true).put("sourceId", id)
                    .put("text", sources.getValue(id)).toString()
        }
        val provider = object : LLMProvider {
            var calls = 0
            override suspend fun complete(messages: JSONArray, tools: JSONArray,
                toolChoice: String): ModelTurn {
                calls++
                return when (calls) {
                    1 -> ModelTurn(null, listOf(NativeToolCall("fake-read", "read_web_page", "{}")))
                    2 -> ModelTurn(claim("Unrelated synthetic model answer."))
                    3 -> {
                        assertEquals("none", toolChoice)
                        assertEquals(0, tools.length())
                        assertTrue(messages.getJSONObject(messages.length() - 1)
                            .getString("content").contains("text_not_quote"))
                        ModelTurn(second)
                    }
                    else -> throw AssertionError("More than one validation retry")
                }
            }
        }
        return NativeToolOrchestrator(provider, listOf(reader),
            mapOf("read_web_page" to ToolPermission.READ_ONLY)) to { provider.calls }
    }

    @Test fun integratedAgentRetriesOnlyOnceAndReturnsFixedJson() = runBlocking {
        val (agent, count) = scriptedAgent(claim(quote))
        val answer = agent.run("Read the synthetic source.")
        assertEquals(3, count())
        assertEquals(1, answer.toolResults.size)
        assertEquals(3, answer.modelRounds)
        assertEquals(quote, flow.verifyClaims(answer.text, sources).displayText)
    }

    @Test fun integratedAgentStopsAfterSecondRejection() = runBlocking {
        val (agent, count) = scriptedAgent(claim("Another unrelated statement."))
        val answer = agent.run("Read the synthetic source.")
        assertEquals(3, count())
        val checked = flow.verifyClaims(answer.text, sources)
        assertNull(checked.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: text_not_quote)", checked.displayText)
    }

    @Test fun systemPromptRequiresIdenticalCompleteQuoteAndMinimumTwenty() = runBlocking {
        var observed = ""
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray,
                toolChoice: String): ModelTurn {
                observed = messages.getJSONObject(0).getString("content")
                return ModelTurn(claim("An unsourced statement.", null))
            }
        }
        NativeToolOrchestrator(provider, emptyList(), emptyMap()).run("Hello")
        assertTrue(observed.contains("text MUST be character-for-character"))
        assertTrue(observed.contains("complete"))
        assertTrue(observed.contains("20 characters"))
    }

    /**
     * Produce a private, reproducible audit attachment from Git-tracked files only.
     * GitHub Actions already uploads the test-results directory as a private artifact.
     * Never collect untracked files, build secrets, .git objects, or local.properties.
     */
    @Test fun auditArchiveContainsExactlyTrackedSourceFiles() {
        val cwd = java.io.File(System.getProperty("user.dir")).canonicalFile
        val root = generateSequence(cwd) { it.parentFile }
            .firstOrNull { java.io.File(it, ".git").exists() }
            ?: error("Git checkout unavailable for source audit")
        val process = ProcessBuilder("git", "ls-files", "-z").directory(root).start()
        val paths = process.inputStream.readBytes().toString(Charsets.UTF_8)
            .split('\u0000').filter { it.isNotEmpty() }.sorted()
        val diagnostic = process.errorStream.readBytes().toString(Charsets.UTF_8)
        check(process.waitFor() == 0) { "git ls-files failed: $diagnostic" }
        assertTrue(paths.size >= 75)
        val reportDir = java.io.File(root, "app/build/test-results/testDebugUnitTest")
            .apply { mkdirs() }
        val archive = java.io.File(reportDir, "IGNACIO-FULL-GIT-TRACKED-SOURCE.zip")
        java.util.zip.ZipOutputStream(archive.outputStream()).use { output ->
            paths.forEach { name ->
                val file = java.io.File(root, name).canonicalFile
                check(file.isFile && file.path.startsWith(root.path + java.io.File.separator))
                val entry = java.util.zip.ZipEntry("Ecangi-ai-agent/" + name)
                entry.time = 0L
                output.putNextEntry(entry)
                file.inputStream().use { it.copyTo(output) }
                output.closeEntry()
            }
        }
        java.util.zip.ZipFile(archive).use { verification ->
            assertEquals(paths.size, verification.size())
            assertNull(verification.entries().asSequence().firstOrNull { entry ->
                entry.name.removePrefix("Ecangi-ai-agent/") !in paths
            })
        }
    }

    @Test fun selfReportedSourceVerificationRemainsUnverifiedAndIsNotPresentedAsFact() {
        val selfClaim = "تحققتُ فعلياً من الصفحة الحالية وأؤكد أنني قرأتها."
        val record = JSONArray().put(JSONObject().put("text", selfClaim)
            .put("quote", JSONObject.NULL).put("sourceId", JSONObject.NULL)).toString()
        val result = flow.verifyClaims(record, emptyMap())
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, result.lines!!.single().status)
        assertTrue(ResearchStep.selfVerificationClaim(selfClaim))
        try {
            ResearchStep.verifiedFinal(record, emptyMap())
            fail("Unverified self-claim must never appear as a verified result")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun incompleteColonQuoteReturnsSpecificReason() {
        val text = "The detailed report lists its primary findings:"
        val json = JSONArray().put(JSONObject().put("text", text).put("quote", text)
            .put("sourceId", id)).toString()
        val outcome = flow.verifyClaims(json, mapOf(id to text))
        assertNull(outcome.lines)
        assertTrue(outcome.displayText.contains("quote_incomplete"))
    }

    @Test fun typedFactAndAnalysisArrayPreservesBasisIndexes() {
        val raw = JSONArray().put(JSONObject().put("type", "fact")
            .put("text", quote).put("quote", quote).put("sourceId", id))
            .put(JSONObject().put("type", "analysis")
                .put("text", "الاستنتاج مرتبط بالمصدر.")
                .put("basis", JSONArray().put(0))).toString()
        val lines = flow.verifyClaims(raw, sources).lines!!
        assertEquals(2, lines.size)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[0].status)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[1].status)
        assertEquals(listOf(0), lines[1].basis)
    }
}
