package org.ecangi.agent.iaaa.metacog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The paid run, approved by the owner on 2026-12-26: 300 questions, once, at most 3 US dollars. app/build.gradle.kts
 * leaves this class out of every test run except the one of the workflow "Phase 15 v2 live comparison".
 */
class LiveCausalPaidTest {
    @Test fun paidComparison() {
        val key = System.getenv("DEEPSEEK_API_KEY").orEmpty().trim()
        assertTrue("Only in its own workflow", System.getenv("EAGLE_LIVE_CAUSAL") == "1" && key.isNotEmpty())
        val out = File("build/causal-live").apply { mkdirs() }
        val file = File(out, "rows.jsonl")
        val purse = LivePurse(LIMIT_MICROS)
        val readerMeter = LiveMeter(purse)
        val deepMeter = LiveMeter(purse)
        val exam = LiveCausalExam(DeepSeekNativeProvider({ key }, client = readerMeter.client(90)),
            DeepSeekNativeProvider({ key }, client = deepMeter.client(600)))
        val rows = ArrayList<JSONObject>()
        val gate = Semaphore(PARALLEL)
        val planned = LiveQuestion.all()
        runBlocking(Dispatchers.IO) {
            planned.map { q ->
                async {
                    gate.withPermit {
                        val row = exam.ask(q)
                        synchronized(rows) { rows += row; file.appendText("$row\n") }
                    }
                }
            }.awaitAll()
        }
        val report = CausalReport.of(rows) + "\nreader: $readerMeter\ndeep: $deepMeter\nbooked in all " +
            "${SpendMeter.usd(purse.spent)} in ${purse.requests} requests, limit reached: ${purse.closed}, " +
            "doubts: ${purse.doubts}\nThe booking follows DeepSeek's price list; the real bill was not checked."
        File(out, "report.txt").writeText(report)
        println(report)
        assertEquals("Every question needs a row", planned.size, rows.size)
    }

    private companion object {
        const val PARALLEL = 6
        /** Ten cents below what the owner approved. */
        const val LIMIT_MICROS = 2_900_000L
    }
}
