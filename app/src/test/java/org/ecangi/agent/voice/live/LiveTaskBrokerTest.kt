package org.ecangi.agent.voice.live

import com.google.firebase.ai.type.FunctionCallPart
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveTaskBrokerTest {
    private fun answer(text: String) = EagleLiveBridge.Result(text, text)
    private fun call(id: String, question: String) =
        FunctionCallPart("ask_eagle", mapOf("question" to JsonPrimitive(question)), id)
    private fun status(response: com.google.firebase.ai.type.FunctionResponsePart) =
        (response.response["status"] as JsonPrimitive).content

    @Test fun longTaskAcknowledgedAndNextSpokenCallAcceptedBeforeCompletion() = runTest {
        val broker = LiveTaskBroker(this, quickWaitMs = 100)
        val release = CompletableDeferred<Unit>()
        val executed = mutableListOf<String>()
        val bridge = EagleLiveBridge({ true }, { true }, { q ->
            broker.dispatch(q, { request ->
                executed += request
                if (request == "long") release.await()
                answer(request)
            })
        }, { true })
        val first = async { bridge.handle(call("1", "long")) }
        runCurrent(); advanceTimeBy(101); runCurrent()
        assertEquals("RUNNING", status(first.await()))
        val second = async { bridge.handle(call("2", "next")) }
        runCurrent(); advanceTimeBy(101); runCurrent()
        assertEquals("QUEUED", status(second.await()))
        assertEquals(listOf("long"), executed)
        assertEquals("RUNNING", status(bridge.handle(call("3", "حالة المهمة رقم ١"))))
        release.complete(Unit); runCurrent()
        assertEquals(listOf("long", "next"), executed)
        val result = bridge.handle(call("4", "نتيجة المهمة رقم 1"))
        assertEquals("ANSWER", status(result))
        assertEquals("long", (result.response["answer"] as JsonPrimitive).content)
        broker.close()
    }

    @Test fun threeNumberedTasksPublishTheirIndependentLocalResultsWithoutDisclosure() = runTest {
        val broker = LiveTaskBroker(this, quickWaitMs = 100)
        val release = CompletableDeferred<Unit>()
        val executed = mutableListOf<String>()
        val bridge = EagleLiveBridge({ true }, { true }, { q ->
            broker.dispatch(q, { request ->
                executed += request
                if (request == "first") release.await()
                if (request == "third") answer("must not display").copy(failed = true)
                else answer("local " + request)
            })
        }, { false })
        for (label in listOf("first", "second", "third")) {
            val reply = async { bridge.handle(call(label, label)) }
            runCurrent(); advanceTimeBy(101); runCurrent()
            val response = reply.await()
            assertTrue(status(response) in setOf("QUEUED", "RUNNING"))
            assertFalse((response.response["answer"] as JsonPrimitive).content.contains("local "))
        }
        assertEquals(listOf("RUNNING", "QUEUED", "QUEUED"), broker.rows.value.map { it.state })
        release.complete(Unit); runCurrent()
        assertEquals(listOf("first", "second", "third"), executed)
        assertEquals(listOf(1L, 2L, 3L), broker.rows.value.map { it.id })
        assertEquals(listOf("COMPLETED", "COMPLETED", "FAILED"), broker.rows.value.map { it.state })
        assertEquals(listOf("local first", "local second", null), broker.rows.value.map { it.displayResult })
        assertTrue(broker.rows.value.all { it.backgroundFinished })
        val remote = bridge.handle(call("later", "نتيجة المهمة رقم 1"))
        assertEquals("SHARE_NOT_AUTHORIZED", status(remote))
        broker.close()
        assertTrue(broker.rows.value.isEmpty())
    }

    @Test fun independentPublicResearchDoesNotBlockOrderedPhoneCore() = runTest {
        val broker = LiveTaskBroker(this, quickWaitMs = 100)
        val release = CompletableDeferred<Unit>()
        val core = mutableListOf<String>()
        val research = mutableListOf<String>()
        val first = async {
            broker.dispatch("ابحث في الخلفية عن تاريخ لبنان", { q -> core += q; answer(q) },
                { q -> research += q; release.await(); answer("verified research") })
        }
        runCurrent(); advanceTimeBy(101); runCurrent()
        assertEquals("RUNNING", first.await().status)
        assertEquals("phone opened", broker.dispatch("افتح الصور", { q -> core += q; answer("phone opened") },
            { error("must not use research lane") }).spoken)
        assertEquals(listOf("افتح الصور"), core)
        assertEquals(1, research.size)
        release.complete(Unit); runCurrent()
        assertEquals("verified research", broker.dispatch("نتيجة المهمة رقم 1", { error("must not run") }).spoken)
        broker.close()
    }

    @Test fun cancellationStopsOnlyChosenTaskAndDoesNotReplay() = runTest {
        val broker = LiveTaskBroker(this, quickWaitMs = 100)
        val first = async { broker.dispatch("long", { awaitCancellation() }) }
        runCurrent(); advanceTimeBy(101); runCurrent()
        assertEquals("RUNNING", first.await().status)
        val stop = broker.dispatch("ألغ المهمة رقم 1", { error("must not run") })
        assertTrue(stop.status in setOf("CANCELLING", "CANCELLED"))
        runCurrent()
        assertEquals("CANCELLED", broker.dispatch("حالة المهمة رقم 1", { error("must not run") }).status)
        assertEquals("next", broker.dispatch("next", { answer(it) }).spoken)
        broker.close()
    }

    @Test fun queueFullAndTimeoutAreHonestAndRecover() = runTest {
        val broker = LiveTaskBroker(this, quickWaitMs = 100, executionTimeoutMs = 500, maxActive = 1)
        val first = async { broker.dispatch("long", { awaitCancellation() }) }
        runCurrent(); advanceTimeBy(101); runCurrent()
        assertEquals("RUNNING", first.await().status)
        assertEquals("QUEUE_FULL", broker.dispatch("next", { error("must not run") }).status)
        advanceTimeBy(500); runCurrent()
        assertEquals("TIMEOUT", broker.dispatch("حالة المهمة رقم 1", { error("must not run") }).status)
        assertEquals("recovered", broker.dispatch("recovered", { answer(it) }).spoken)
        broker.close()
    }

    @Test fun resultStillRequiresSeparateDisclosureConsentAfterReconnect() = runTest {
        val broker = LiveTaskBroker(this, quickWaitMs = 100)
        val release = CompletableDeferred<Unit>()
        val firstBridge = EagleLiveBridge({ true }, { true }, { q ->
            broker.dispatch(q, { release.await(); answer("private result") })
        }, { false })
        val first = async { firstBridge.handle(call("1", "long")) }
        runCurrent(); advanceTimeBy(101); runCurrent()
        assertEquals("RUNNING", status(first.await()))
        release.complete(Unit); runCurrent()
        val secondBridge = EagleLiveBridge({ true }, { true }, { q ->
            broker.dispatch(q, { error("must not run") })
        }, { false })
        val response = secondBridge.handle(call("2", "نتيجة المهمة رقم 1"))
        assertEquals("SHARE_NOT_AUTHORIZED", status(response))
        assertEquals("", (response.response["answer"] as JsonPrimitive).content)
        broker.close()
    }

    @Test fun disconnectingToolWaitBeforeAcknowledgementCancelsJob() = runTest {
        val broker = LiveTaskBroker(this, quickWaitMs = 100)
        var exited = false
        val first = launch { broker.dispatch("long", { try { awaitCancellation() } finally { exited = true } }) }
        runCurrent(); first.cancelAndJoin(); runCurrent()
        assertTrue(exited)
        assertEquals("CANCELLED", broker.dispatch("حالة المهمة رقم 1", { error("must not run") }).status)
        broker.close()
    }

    @Test fun onlyExplicitPublicResearchCanUseIndependentLane() {
        assertTrue(LiveTaskBroker.isExplicitPublicResearch("ابحث في الخلفية عن تاريخ لبنان"))
        assertTrue(LiveTaskBroker.isExplicitPublicResearch("Research public sources about Beirut"))
        assertFalse(LiveTaskBroker.isExplicitPublicResearch("لا تبحث في الخلفية عن هذا الموضوع"))
        assertFalse(LiveTaskBroker.isExplicitPublicResearch("افتح الصور وابحث في الخلفية"))
        assertFalse(LiveTaskBroker.isExplicitPublicResearch("ابحث عن ملفاتي الخاصة"))
    }

    @Test fun unverifiedOutcomeIsNeverReportedAsCompleted() = runTest {
        val broker = LiveTaskBroker(this, quickWaitMs = 100)
        broker.dispatch("ابحث في الخلفية عن أسعار الكهرباء", { EagleLiveBridge.Result("w", "s", failed = true) })
        advanceUntilIdle()
        val status = broker.dispatch("حالة المهمة رقم 1", { error("must not run") })
        assertNotEquals("COMPLETED", status.status)
        assertEquals("CORE_UNAVAILABLE", status.status)
    }
}
