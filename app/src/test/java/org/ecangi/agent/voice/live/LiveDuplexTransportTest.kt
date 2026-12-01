package org.ecangi.agent.voice.live

import com.google.firebase.ai.type.FunctionCallPart
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

/** Transport-facing acceptance scenario, with a fake Eagle core and no cloud credentials. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveDuplexTransportTest {
    @Test fun openCountAndFollowUpAllUseOneCoreEvenWhenCallsPrecedeTranscripts() = runTest {
        val authority = LiveVoiceAuthority()
        val executed = mutableListOf<String>()
        var foregroundApp = "eagle"
        val outputs = mutableListOf<String>()
        val bridge = EagleLiveBridge({ true }, { q -> authority.claim(q) { testScheduler.currentTime } },
            { q ->
                executed += q
                val result = when(q) {
                    "افتح الصور" -> { foregroundApp = "photos"; "تم فتح الصور" }
                    "كم صورة تظهر؟" -> { assertEquals("photos", foregroundApp); "تظهر 7 صور في الاختبار" }
                    "افتح الحاسبة" -> { foregroundApp = "calculator"; "تم فتح الحاسبة" }
                    else -> error("unexpected request")
                }
                EagleLiveBridge.Result(result, result)
            }, { true })
        val pump = LiveToolPump(bridge::handle, { replies ->
            outputs += replies.map { (it.response["answer"] as JsonPrimitive).content }
        })
        val worker = launch { pump.run() }
        listOf("افتح الصور","كم صورة تظهر؟","افتح الحاسبة").forEachIndexed { i, q ->
            pump.submit(listOf(FunctionCallPart("ask_eagle", mapOf("question" to JsonPrimitive(q)), "turn-$i")))
            runCurrent()
            assertTrue(pump.busy)
            authority.input(q, testScheduler.currentTime)
            advanceTimeBy(200); runCurrent()
            assertFalse(pump.busy)
            authority.nextTurn()
        }
        assertEquals(listOf("افتح الصور","كم صورة تظهر؟","افتح الحاسبة"), executed)
        assertEquals(listOf("تم فتح الصور","تظهر 7 صور في الاختبار","تم فتح الحاسبة"), outputs)
        assertEquals("calculator", foregroundApp)
        pump.close(); worker.cancelAndJoin()
    }
}
