package org.ecangi.agent.iaaa.cognitionruntime

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.StructuredReplyScope
import org.ecangi.agent.iaaa.metacog.MetacognitiveEngine
import org.ecangi.agent.iaaa.metacog.ModelPaths
import org.ecangi.agent.iaaa.metacog.Stakes
import org.ecangi.agent.iaaa.metacog.TaskKind
import org.ecangi.agent.iaaa.metacog.TaskProfile
import org.ecangi.agent.iaaa.metacog.Verdict
import org.ecangi.agent.iaaa.provider.BackupRoute
import org.ecangi.agent.iaaa.provider.ContextFit
import org.ecangi.agent.iaaa.provider.RequestTooLarge
import org.ecangi.agent.iaaa.provider.FreeFirstRoute
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Metamorphic oracle: the same numeric response must not lose proof solely because routing changes. */
class StructuredCognitionRouteTest {
    private val question = "125 * 16"
    private val scripted = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            ModelTurn("""{"answer":"2000","assumptions":[]}""", finishReason = "stop")
    }
    private val rejected = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            throw IOException("HTTP 401 synthetic")
    }
    private fun routedFree() = GeminiFallbackProvider(rejected, { error("no Gemini") }, { false }).apply {
        freeFirst = FreeFirstRoute({ true }, { false }, { listOf(FreeFirstRoute.Candidate("synthetic-free", { true },
            scripted)) }, { "unavailable" })
    }
    private suspend fun prove(provider: LLMProvider) = MetacognitiveEngine(
        ModelPaths(CognitiveProvider(provider, { true }), question, "selected-route"),
            checkNotNull(NativeArithmeticProof.forQuestion(question)))
        .solve(TaskProfile(TaskKind.CALCULATION, Stakes.LOW))

    @Test fun directAndFreeRoutePreserveTheSameIndependentNumericProof() = runBlocking {
        val direct = GeminiFallbackProvider(scripted, { error("no Gemini") }, { false })
        for (provider in listOf(direct, routedFree())) {
            val finding = prove(provider)
            assertEquals(Verdict.VERIFIED, finding.verdict)
            assertEquals("2000", finding.answer)
            assertEquals(1, finding.paths.size)
        }
    }

    @Test fun fullBackupRouteDoesNotInsertDisplayNoticeIntoMachineAnswer() = runBlocking {
        val provider = GeminiFallbackProvider(rejected, { error("no Gemini") }, { false },
            BackupRoute("synthetic-backup", true, scripted), { true })
        val finding = prove(provider)
        assertEquals(Verdict.VERIFIED, finding.verdict)
        assertEquals("2000", finding.answer)
        assertEquals(1, finding.paths.size)
    }

    @Test fun ordinaryVisibleReplyStillNamesTheProvider() = runBlocking {
        val provider = routedFree()
        val finding = provider.complete(JSONArray().put(JSONObject().put("role", "user").put("content", question)),
            JSONArray(), "none")
        val visible = JSONObject(finding.content).getString("answer")
        assertTrue(visible.contains("synthetic-free"))
        assertTrue(visible.endsWith("2000"))
    }

    @Test fun questionOnlyBackupsCannotBeUsedAsStructuredProof() = runBlocking {
        var backupCalls = 0
        var geminiCalls = 0
        val questionOnly = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                backupCalls++
                return scripted.complete(messages, tools, toolChoice)
            }
        }
        val provider = GeminiFallbackProvider(rejected, { geminiCalls++; error("not authorized for this contract") },
            { true },
            BackupRoute("synthetic-limited", false, questionOnly), { true })
        val finding = prove(provider)
        assertEquals(Verdict.NO_ANSWER, finding.verdict)
        assertEquals(0, backupCalls)
        assertEquals(0, geminiCalls)
    }

    @Test fun internalProofNeverSilentlyShortensTheEvidenceWhileNormalChatMay() = runBlocking {
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", "fixed contract"))
            .put(JSONObject().put("role", "user").put("content", "synthetic earlier fact"))
            .put(JSONObject().put("role", "assistant").put("content", "old reply"))
            .put(JSONObject().put("role", "user").put("content", question))
        var tries = 0
        val refuse = withContext(StructuredReplyScope()) {
            runCatching { ContextFit.complete(messages, question) {
                tries++
                if (tries == 1) throw RequestTooLarge() else ModelTurn("2000")
            } }.exceptionOrNull()
        }
        assertTrue(refuse is RequestTooLarge)
        assertEquals(1, tries)
        tries = 0
        val normal = ContextFit.complete(messages, question) {
            tries++
            if (tries == 1) throw RequestTooLarge() else ModelTurn("2000")
        }
        assertEquals(2, tries)
        assertTrue(normal.content.orEmpty().contains(ContextFit.notice("en")))
    }

}
