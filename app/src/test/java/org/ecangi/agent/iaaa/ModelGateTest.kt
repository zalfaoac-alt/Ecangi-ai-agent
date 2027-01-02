package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.GeminiVisionClient
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.modules.WorkLease
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The models here have no guard of their own, so only the common gate can stop a question. */
class ModelGateTest {
    private val question = JSONArray().put(JSONObject().put("role", "user").put("content",
        "What is the capital of France?"))
    private val foreign = """{"mode":"chat","language":"en","answer":"Die Hauptstadt von Frankreich ist Paris und liegt an der Seine.","citations":[]}"""
    /** The app's own form, cut in the middle: the one reply that is asked for again. */
    private val broken = "{\"mode\":\"chat\",\"answer\""
    private var asked = 0

    private fun raw(vararg replies: String, onAsk: () -> Unit = {}) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            val reply = replies[minOf(asked, replies.lastIndex)]
            asked++
            onAsk()
            return ModelTurn(reply)
        }
    }

    private suspend fun stopped(work: suspend () -> Unit) {
        val end = runCatching { withContext(WorkLease { false }) { work() } }.exceptionOrNull()
        assertTrue("$end", end is CancellationException)
    }

    @Test fun workHeSwitchedOffAsksNoModelAtAll() = runBlocking {
        stopped { raw("late").ask(question) }
        stopped { EnvelopeReplyGuard.ensure(raw("late"), question, broken) }
        stopped { EnvelopeReplyGuard.finalize(raw("late"), question, "What is the capital of France?",
            EnvelopeReplyGuard.Draft(broken, failClosed = true)) }
        stopped { ModelTransportRetry.complete(raw("late"), question, JSONArray(), "auto") }
        stopped { NativeToolOrchestrator(raw("late"), emptyList(), emptyMap()).run("What is the capital of France?") }
        assertEquals(0, asked)
    }

    @Test fun switchedOffDuringTheAnswerItIsNotRepairedAnyMore() = runBlocking {
        var on = true
        val provider = raw("plain words", """{"mode":"chat","answer":"late","citations":[]}""", onAsk = { on = false })
        val end = runCatching { withContext(WorkLease { on }) {
            NativeToolOrchestrator(provider, emptyList(), emptyMap()).run("What is the capital of France?",
                envelopeMode = true)
        } }.exceptionOrNull()
        assertTrue("$end", end is CancellationException)
        assertEquals(1, asked)
    }

    @Test fun geminiSendsNothingEitherNotEvenARepeat() = runBlocking {
        var on = true
        var sent = 0
        val client = GeminiVisionClient({ "fixture" }, models = listOf("m"), networkDelays = listOf(0L),
            busyDelays = listOf(0L),
            send = { _, _, _ -> sent++; on = false; 503 to "" })
        val end = runCatching { withContext(WorkLease { on }) { client.generate("""{"contents":[]}""") } }.exceptionOrNull()
        assertTrue("$end", end is CancellationException)
        assertEquals(1, sent)
    }

    @Test fun ordinaryWorkIsStillAskedAndRepaired() = runBlocking {
        val good = """{"mode":"chat","answer":"Paris","citations":[]}"""
        withContext(WorkLease { true } + DeepThinking()) {
            assertEquals(EnvelopeReplyGuard.Kept(good, 1),
                EnvelopeReplyGuard.ensure(raw(good), question, broken))
        }
        assertEquals(1, asked)
    }

    /** After the one extra call a valid answer in another language is shown as it is: no correction is bought. */
    @Test fun afterTheLastCallNeitherFormNorLanguageIsAskedFor() = runBlocking {
        val route = DeepThinking().apply { repeat(2) { accepts(ModelTurn("", finishReason = "length")) };
            takeLastTry() }
        withContext(route) {
            for (text in listOf(broken, foreign)) assertEquals(EnvelopeReplyGuard.Kept(text, 0),
                EnvelopeReplyGuard.finalize(raw("late"), question, "What is the capital of France?",
                EnvelopeReplyGuard.Draft(text, failClosed = true)))
            assertTrue(runCatching { raw("late").ask(question) }.exceptionOrNull() is ProviderFailure.LastTry)
        }
        assertEquals(0, asked)
    }

    /** A new feature cannot go round the gate: only adapters that pass a question on may call a model directly. */
    @Test fun onlyAdaptersCallAModelDirectly() {
        val adapters = setOf("ModelGate.kt", "GeminiFallbackProvider.kt", "FreeProviderRuntime.kt", "FreeFirstRoute.kt",
            "DynamicProviderRuntime.kt", "DynamicProviderRoute.kt", "OvernightAuthorization.kt", "BackupRoute.kt",
            "TraceRuntime.kt", "BudgetHandover.kt")
        // a task store and a file download
        val noModels = setOf("BackgroundTaskWorker.kt", "ComposioExecutionTool.kt")
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val direct = Regex("""(?<!ModelTransportRetry)\.complete\s*\((?:[^(),]|\([^()]*(?:\([^()]*\)[^()]*)*\))+,\s*[\w.]+(?:\(\))?\s*,""")
        val found = root.walkTopDown().filter { it.extension == "kt" && direct.containsMatchIn(it.readText()) }.map {
            it.name }.toSet()
        assertTrue("the search still finds the adapters",
            "GeminiFallbackProvider.kt" in found && "TraceRuntime.kt" in found)
        assertEquals(emptySet<String>(), found - adapters - noModels)
    }
}
