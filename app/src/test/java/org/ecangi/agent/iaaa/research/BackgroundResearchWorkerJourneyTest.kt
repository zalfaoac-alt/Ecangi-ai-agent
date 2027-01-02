package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.BackgroundTaskController
import org.ecangi.agent.iaaa.createResearch
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Real task store, real research engine, real replay boundaries and final typed report, synthetic network. */
class BackgroundResearchWorkerJourneyTest {
    @get:Rule val folder = TemporaryFolder()
    private val root get() = File(folder.root, "background-research")
    private val store get() = BackgroundTaskStore(folder.root)
    private val turn = "123e4567-e89b-12d3-a456-426614174000"
    private val pageId = "123e4567-e89b-12d3-a456-426614174001"
    private val quote = "Alpha advertises a research analyst position."
    private val spec = ResearchTaskSpec(turn, "Research synthetic jobs.", "fixture", "a".repeat(64))
    private class Trace(var fail: Boolean = false, var refusal: Exception? = null, var cancel: (() -> Unit)? = null) {
        var models = 0
        var searches = 0
        var reads = 0
    }

    private fun create(turnId: String = turn): BackgroundTaskStore.Task {
        val scheduler = object : BackgroundTaskController.Scheduler {
            private val active = mutableSetOf<String>()
            override fun enqueue(taskId: String, append: Boolean) { active += taskId }
            override fun cancel(taskId: String) { active.remove(taskId) }
            override fun isActive(taskId: String) = taskId in active
        }
        val receipt = BackgroundTaskController(store, scheduler, root).createResearch(spec.copy(turnId = turnId))
        assertTrue(receipt.scheduled)
        return requireNotNull(store.get(receipt.taskId))
    }

    private fun model(trace: Trace) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            trace.models++
            if (trace.fail) throw java.io.IOException("synthetic unknown after wire")
            trace.refusal?.let { throw it }
            trace.cancel?.invoke()
            val p = messages.getJSONObject(messages.length() - 1).getString("content")
            return ModelTurn(when {
                p.contains("Write the web searches") -> """{"queries":[{"query":"synthetic jobs","goal":"jobs"}]}"""
                p.contains("Extract every learning") -> """{"learnings":[
                    {"text":"$quote","quote":"$quote","sourceId":"$pageId"}],"followUps":[]}"""
                p.contains("Verified learnings") -> """{"mode":"research","answer":"$quote [1]",
                    "citations":[{"n":1,"sourceId":"$pageId","quote":"$quote"}]}"""
                p.contains("EAGLE_GOAL_REVIEW_V1") -> """{"allExplicitGoalsAccountedFor":true,
                    "goals":[{"requestQuote":"synthetic jobs","status":"covered",
                    "answerQuote":"$quote [1]","citations":[1]}]}"""
                "Split the request" in p || "Judge the state" in p || "Which of these pages" in p -> "{}"
                else -> error("Unexpected model call")
            })
        }
    }

    private fun tools(trace: Trace): List<NativeTool> {
        val search = object : NativeTool {
            override val definition = ToolDefinition("web_search", "", JSONObject(
                """{"type":"object","properties":{"query":{"type":"string"},"purpose":{"type":"string"}},"required":["query"]}"""))
            override suspend fun execute(arguments: JSONObject): String {
                trace.searches++
                return """{"results":[{"url":"https://fixture.example/jobs"}]}"""
            }
        }
        val read = object : NativeTool {
            override val definition = ToolDefinition("read_web_page", "", JSONObject(
                """{"type":"object","properties":{"url":{"type":"string"}},"required":["url"]}"""))
            override suspend fun execute(arguments: JSONObject): String {
                trace.reads++
                return """{"success":true,"httpCode":200,"url":"https://fixture.example/jobs","sourceId":"$pageId","text":"$quote"}"""
            }
        }
        return listOf(search, read, ArithmeticNativeTool())
    }

    private suspend fun advance(task: BackgroundTaskStore.Task, trace: Trace, worker: String):
        BackgroundResearchWork.Outcome =
        BackgroundResearchWork.advance(store, BackgroundResearchWork.Claim(task.id, worker, task.steps.single().id),
            authority = { true }) { current, owns ->
            ResearchTaskExecutor(model(trace), tools(trace)).execute(current, File(root, "${task.id}.json"), owns)
        }

    @Test fun realWorkerPublishesOneTypedResearchReportAndNeverRepeatsIt() = runBlocking {
        val task = create()
        val trace = Trace()
        assertEquals(BackgroundResearchWork.Outcome.FINISHED, advance(task, trace, "worker"))
        val complete = requireNotNull(store.get(task.id))
        val report = requireNotNull(complete.report)
        assertTrue(report.answer.contains(quote))
        assertTrue("every part answered, every sentence supported", report.assessedComplete)
        assertNotNull(report.verification)
        assertEquals(1, trace.searches)
        assertEquals(1, trace.reads)
        assertEquals(BackgroundTaskStore.State.COMPLETED, complete.state)
        val before = trace.models
        assertEquals(BackgroundResearchWork.Outcome.SKIPPED, advance(task, trace, "worker-2"))
        assertEquals(before, trace.models)
        assertEquals(report, store.get(task.id)?.report)
    }

    /** The connection fails a few times: the task waits its turn each time, then stops for the owner, who may go on. */
    @Test fun aLostConnectionIsTriedAgainAFewTimesThenTheOwnerDecides() = runBlocking {
        val task = create()
        val trace = Trace(fail = true)
        repeat(BackgroundResearchJournal.MAX_TRIES - 1) {
            assertEquals(BackgroundResearchWork.Outcome.INTERRUPTED, advance(task, trace, "worker"))
            assertEquals(BackgroundTaskStore.State.QUEUED, store.get(task.id)?.state)
        }
        assertEquals(BackgroundResearchWork.Outcome.PAUSED, advance(task, trace, "worker"))
        assertEquals("RESEARCH_OUTCOME_UNKNOWN", store.get(task.id)?.errorCode)
        assertEquals(BackgroundResearchJournal.MAX_TRIES, trace.models)
        assertEquals(null, store.get(task.id)?.report)
        trace.fail = false
        assertEquals("A paused task starts no work by itself", BackgroundResearchWork.Outcome.SKIPPED,
            advance(task, trace, "w2"))
        val scheduler = object : BackgroundTaskController.Scheduler {
            private val active = mutableSetOf<String>()
            override fun enqueue(taskId: String, append: Boolean) { active += taskId }
            override fun cancel(taskId: String) { active.remove(taskId) }
            override fun isActive(taskId: String) = taskId in active
        }
        assertTrue(BackgroundTaskController(store, scheduler, root).resume(task.id))
        assertEquals(BackgroundResearchWork.Outcome.FINISHED, advance(task, trace, "worker-2"))
        assertEquals(1, trace.searches)
        assertNotNull(store.get(task.id)?.report)
    }

    /** His spending limit, his credit and his key: no further try can help, so none is made and the reason is said. */
    @Test fun aRefusalOnlyHeCanEndIsNeitherRepeatedNorCalledALostConnection() = runBlocking {
        val refusals = listOf(
            "RESEARCH_BUDGET_REACHED" to org.ecangi.agent.iaaa.spend.SpendMeter.BudgetReached("deepseek", "limit"),
            "RESEARCH_CREDIT_ENDED" to java.io.IOException("DeepSeek HTTP 402: no balance"),
            "RESEARCH_KEY_REFUSED" to java.io.IOException("DeepSeek HTTP 401: bad key"),
            "RESEARCH_KEY_REFUSED" to java.io.IOException("DeepSeek HTTP 403: not allowed"),
            "RESEARCH_KEY_REFUSED" to org.ecangi.agent.iaaa.DeepSeekKeyMissing(),
            "RESEARCH_REQUEST_REFUSED" to java.io.IOException("DeepSeek HTTP 400: bad request"),
            // A refusal that passes: it was saved as the answer, so "Resume" met it again for ever.
            "RESEARCH_SERVICE_UNAVAILABLE" to org.ecangi.agent.iaaa.ProviderFailure.Unavailable("service is off"))
        val task = create()
        val trace = Trace()
        refusals.forEachIndexed { i, (code, refusal) ->
            trace.refusal = refusal
            assertEquals(BackgroundResearchWork.Outcome.PAUSED, advance(task, trace, "worker-$i"))
            assertEquals(code, store.get(task.id)?.errorCode)
            assertEquals("asked once", i + 1, trace.models)
            assertTrue(BackgroundTaskController(store, QuietScheduler(), root).resume(task.id))
        }
        trace.refusal = null
        assertEquals(BackgroundResearchWork.Outcome.FINISHED, advance(task, trace, "worker-last"))
        assertNotNull(store.get(task.id)?.report)
    }

    /** A service that goes away after a page was found must not end the research with a cut report. */
    @Test fun aServiceLostInTheMiddleNeverEndsTheResearchWithACutReport() = runBlocking {
        val calm = create()
        assertEquals(BackgroundResearchWork.Outcome.FINISHED, advance(calm, Trace(), "calm"))
        val whole = requireNotNull(store.get(calm.id)?.report).answer
        assertTrue(whole, whole.contains(quote))
        val stages = listOf("Extract every learning", "Verified learnings", "EAGLE_GOAL_REVIEW_V1")
        for (stage in stages) for (lost in listOf(true, false)) {
            val name = "$stage lost=$lost"
            val task = create(java.util.UUID.randomUUID().toString())
            val trace = Trace()
            val real = model(trace)
            var left = 1
            val once = object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    val asked = messages.getJSONObject(messages.length() - 1).getString("content")
                    if (stage in asked && left-- > 0) throw if (lost)
                        org.ecangi.agent.iaaa.ProviderFailure.Uncertain("lost") else
                        org.ecangi.agent.iaaa.ProviderFailure.Unavailable("off")
                    return real.complete(messages, tools, toolChoice)
                }
            }
            suspend fun go(worker: String) = BackgroundResearchWork.advance(store, BackgroundResearchWork.Claim(task.id,
                worker, task.steps.single().id), authority = { true }) { current, owns ->
                ResearchTaskExecutor(once, tools(trace)).execute(current, File(root, "${task.id}.json"), owns)
            }
            assertEquals(name, if (lost) BackgroundResearchWork.Outcome.INTERRUPTED
                else BackgroundResearchWork.Outcome.PAUSED, go("w1"))
            assertEquals(name, null, store.get(task.id)?.report)
            if (!lost) assertTrue(name, BackgroundTaskController(store, QuietScheduler(), root).resume(task.id))
            assertEquals(name, BackgroundResearchWork.Outcome.FINISHED, go("w2"))
            val answer = requireNotNull(store.get(task.id)?.report).answer
            assertEquals(name, whole, answer)
        }
    }

    private class QuietScheduler : BackgroundTaskController.Scheduler {
        private val active = mutableSetOf<String>()
        override fun enqueue(taskId: String, append: Boolean) { active += taskId }
        override fun cancel(taskId: String) { active.remove(taskId) }
        override fun isActive(taskId: String) = taskId in active
    }

    /** One call was cancelled from elsewhere while the worker itself goes on: the task must not stay "running". */
    @Test fun aCallCancelledFromElsewhereGivesTheTaskBack() = runBlocking {
        val task = create()
        val trace = Trace(cancel = { throw kotlinx.coroutines.CancellationException("another request was stopped") })
        assertEquals(BackgroundResearchWork.Outcome.INTERRUPTED, advance(task, trace, "worker"))
        assertEquals(BackgroundTaskStore.State.QUEUED, store.get(task.id)?.state)
        assertEquals(null, store.get(task.id)?.lease)
    }

    /** Replay a real completed engine prefix, but simulate interruption before the task report is published. */
    private suspend fun prepareReplay(task: BackgroundTaskStore.Task, trace: Trace): File {
        val journal = File(root, "${task.id}.json")
        val outcome = BackgroundResearchWork.advance(store,
            BackgroundResearchWork.Claim(task.id, "first-worker", task.steps.single().id), authority = { true }) {
                current, owns ->
            ResearchTaskExecutor(model(trace), tools(trace)).execute(current, journal, owns)
            error("synthetic interruption before publication")
        }
        assertEquals(BackgroundResearchWork.Outcome.PAUSED, outcome)
        assertEquals(null, store.get(task.id)?.report)
        assertTrue(store.resume(task.id))
        return journal
    }

    private suspend fun assertShortenedReplayPaused(pending: Boolean) {
        val task = create()
        val trace = Trace()
        val journal = prepareReplay(task, trace)
        val document = JSONObject(SecureJson.decode(journal.readBytes()))
        document.getJSONArray("operations").put(JSONObject().put("operation", "MODEL")
            .put("hash", "b".repeat(64)).put("state", if (pending) "PENDING" else "RETURNED")
            .put("result", if (pending) JSONObject.NULL else "synthetic returned suffix"))
        SecureJson.write(journal, document.toString())
        val callsBefore = listOf(trace.models, trace.searches, trace.reads)
        val journalBefore = journal.readBytes().toList()
        assertEquals(BackgroundResearchWork.Outcome.PAUSED, advance(task, trace, "second-worker"))
        assertEquals(if (pending) "RESEARCH_OUTCOME_UNKNOWN" else "RESEARCH_REPLAY_MISMATCH", store.get(task.id)
            ?.errorCode)
        assertEquals(null, store.get(task.id)?.report)
        assertEquals(callsBefore, listOf(trace.models, trace.searches, trace.reads))
        assertEquals(journalBefore, journal.readBytes().toList())
    }

    @Test fun unconsumedPendingSuffixCannotPublishEvenIfEngineReturnsNormally() = runBlocking {
        assertShortenedReplayPaused(true)
    }

    @Test fun unconsumedReturnedSuffixCannotSilentlyDisappear() = runBlocking {
        assertShortenedReplayPaused(false)
    }

    @Test fun fullyConsumedReplayCanPublishWithoutAnotherExternalCall() = runBlocking {
        val task = create()
        val trace = Trace()
        prepareReplay(task, trace)
        val before = listOf(trace.models, trace.searches, trace.reads)
        assertEquals(BackgroundResearchWork.Outcome.FINISHED, advance(task, trace, "second-worker"))
        assertEquals(before, listOf(trace.models, trace.searches, trace.reads))
        assertNotNull(store.get(task.id)?.report)
    }

    @Test fun stopDuringProviderDispatchCannotContinueOrPublish() = runBlocking {
        val task = create()
        val trace = Trace(cancel = { store.cancel(task.id) })
        assertEquals(BackgroundResearchWork.Outcome.SKIPPED, advance(task, trace, "worker"))
        assertEquals(BackgroundTaskStore.State.CANCELLED, store.get(task.id)?.state)
        assertEquals(1, trace.models)
        assertEquals(0, trace.searches)
        assertEquals(null, store.get(task.id)?.report)
    }

    /** Android stops a worker after ten minutes, or the process dies: the same job then runs again. */
    @Test fun aRunCutInsideACallGoesOnFromThereAndEndsWithTheReport() = runBlocking {
        val task = create()
        val trace = Trace()
        val system = kotlinx.coroutines.Job()
        trace.cancel = { system.cancel(); throw kotlinx.coroutines.CancellationException(
            "the system stopped the worker") }
        assertTrue(runCatching { kotlinx.coroutines.withContext(system) { advance(task, trace, "worker") } }.isFailure)
        assertEquals(BackgroundTaskStore.State.RUNNING, store.get(task.id)?.state)
        trace.cancel = null
        assertEquals(BackgroundResearchWork.Outcome.FINISHED, advance(task, trace, "worker"))
        assertTrue(requireNotNull(store.get(task.id)?.report).answer.contains(quote))
        assertEquals(1, trace.searches)
    }
}
