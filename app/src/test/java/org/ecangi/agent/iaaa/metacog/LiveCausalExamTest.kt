package org.ecangi.agent.iaaa.metacog

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.spend.SpendBound
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Free checks of the program for the second paid comparison. No outside service is called. */
class LiveCausalExamTest {
    /** Each step is a reply, an exception to throw, or [HANG]. */
    private class Script(private val steps: List<Any?>) : LLMProvider {
        var asked = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            when (val step = steps[asked++]) {
                HANG -> awaitCancellation()
                is Exception -> throw step
                else -> ModelTurn(step as String?)
            }
    }

    private val question = LiveQuestion(JSONObject().put("id", "x").put("type", "ate").put("graph", "g")
        .put("truth", "no").put("text", ModelCausalReader.EXAMPLES[0].first))
    private val form = ModelCausalReader.EXAMPLES[0].second
    private fun says(answer: String) = JSONObject().put("answer", answer).put("assumptions", JSONArray()).toString()
    private fun row(form: List<Any?>, vararg deep: Any?, waitMs: Long = 5_000, pauseMs: Long = 0) =
        runBlocking { LiveCausalExam(Script(form), Script(deep.toList()), pauseMs, waitMs).ask(question) }
    private fun seen(row: JSONObject, vararg names: String) =
        names.map { row.get(it).takeIf { v -> v != JSONObject.NULL } }

    @Test fun threeHundredNewQuestionsHalfYesAndHalfNoInEveryType() {
        val all = LiveQuestion.all()
        assertEquals(CausalReport.PLANNED, all.map { it.id }.toSet().size)
        all.groupBy { it.type }.also { assertEquals(10, it.size) }.values.forEach { type ->
            assertEquals(mapOf("yes" to 15, "no" to 15), type.groupingBy { it.truth }.eachCount())
        }
        val first = LiveQuestion.lines("live_questions_1.txt").map { it.getString("id") }.toSet()
        assertTrue(all.none { it.id in first })
    }

    @Test fun theCalculatorCorrectsAWrongDeepAnswerOnlyWithASecondPath() {
        assertEquals(listOf("yes", "no", "no", "no", "completed"),
            seen(row(listOf(form), says("yes"), says("no")), "deep", "second", "engine", "calculated", "state"))
        val outvoted = row(listOf(form), says("yes"), says("yes"))
        assertEquals("yes", outvoted.get("engine"))
        assertTrue(outvoted.getBoolean("disagreement"))
        assertEquals(listOf("no", null, "no", "completed"),
            seen(row(listOf(form), says("no")), "deep", "second", "engine", "state"))
    }

    @Test fun withoutAUsableFormBothMethodsGiveTheSameAnswer() {
        for (words in listOf("yes", "Yes.", "No, it does not", "maybe")) {
            val r = row(listOf("I cannot do that"), says(words))
            assertEquals(words, r.get("deep"), r.get("engine"))
            assertEquals("completed", r.get("state"))
            assertEquals("I cannot do that", r.getJSONArray("form").getString(0))
        }
        assertEquals(listOf("yes", "no", null), listOf("Yes.", " No, it does not", "nobody").map(LiveCausalExam::plain))
    }

    @Test fun aLostCallIsRepeatedOnceAndThenShownAsFailed() {
        assertEquals("completed", row(listOf(IOException("gone"), form), says("no")).get("state"))
        for (error in listOf(IOException("gone"), JSONException("not a reply"), IllegalStateException("odd"))) {
            val reader = row(listOf(error, error), says("no"))
            assertEquals(listOf("failed", "completed", "no"), seen(reader, "state", "baseline", "deep"))
            assertEquals(2, reader.getJSONArray("troubles").length())
            assertEquals(listOf("failed", "failed", null),
                seen(row(listOf(form), error, error), "state", "baseline", "deep"))
        }
    }

    @Test fun aLostSecondPathKeepsTheSharedDeepAnswer() {
        val gone = IOException("gone")
        val r = row(listOf(form), says("yes"), gone, gone)
        assertEquals(listOf("failed", "completed", "yes"), seen(r, "state", "baseline", "deep"))
        val text = CausalReport.of(listOf(r))
        assertTrue(text, "compared 0, failed 1" in text && "later call failed: right 0 of 1" in text)
    }

    @Test fun aTimeLimitIsAFailureAndNotAnEmptyAnswer() {
        assertEquals("failed", row(listOf(HANG), says("no"), waitMs = 50).get("state"))
        assertEquals(listOf("failed", "failed"), seen(row(listOf(form), HANG, waitMs = 300), "state", "baseline"))
    }

    @Test fun aTimeLimitInThePauseBeforeTheRepeatIsAFailureToo() {
        val gone = IOException("gone")
        val reader = row(listOf(gone, form), says("no"), waitMs = 300, pauseMs = 60_000)
        assertEquals(listOf("failed", 1), listOf(reader.get("state"), reader.getJSONArray("troubles").length()))
        val first = row(listOf(form), gone, says("no"), waitMs = 300, pauseMs = 60_000)
        assertEquals(listOf("failed", "failed", null), seen(first, "state", "baseline", "deep"))
        val second = row(listOf(form), says("yes"), gone, says("no"), waitMs = 300, pauseMs = 60_000)
        assertEquals(listOf("failed", "completed", "yes"), seen(second, "state", "baseline", "deep"))
        val heard = Heard(Script(listOf(gone, form)), 60_000)
        runBlocking { assertEquals(null, withTimeoutOrNull(50) { heard.complete(JSONArray(), JSONArray(), "none") }) }
        assertEquals(1, heard.lost)
    }

    private fun fake(type: String, state: String, deep: String, engine: String) = JSONObject().put("type", type)
        .put("truth", "yes").put("state", state).put("baseline", state).put("deep", deep).put("engine", engine)
        .put("calculated", engine).put("verdict", "AGREED").put("disagreement", deep != engine)
        .put("levels", JSONArray(listOf("deep")))

    private fun exam(failed: Int, better: Int, inOneType: Boolean = false) = List(CausalReport.PLANNED) { i ->
        val lost = if (inOneType) i % 10 == 0 && i / 10 < failed else i < failed
        fake("t${i % 10}", if (lost) "failed" else "completed",
            if (i >= CausalReport.PLANNED - better) "no" else "yes", "yes")
    }

    @Test fun noClaimIsMadeFromAnIncompleteRun() {
        assertTrue("GAIN PROVEN" in CausalReport.of(exam(0, 6)))
        for (rows in listOf(exam(294, 6), exam(16, 6), exam(4, 6, inOneType = true), exam(0, 6).drop(1))) {
            val text = CausalReport.of(rows)
            assertFalse(text, "PROVEN" in text || "READS WELL" in text)
            assertTrue(text, "INCOMPLETE, NO CLAIM" in text)
        }
    }

    @Test fun lostQuestionsCountAgainstEveryClaim() {
        // 6 against 0 looks sure, but the 15 lost ones could all have gone the other way.
        val open = CausalReport.of(exam(15, 6))
        assertTrue(open, "285 compared questions only: better 6, worse 0, p 0.0313" in open)
        assertTrue(open, "GAIN NOT PROVEN" in open)
        assertTrue("GAIN PROVEN" in CausalReport.of(exam(15, 40)))
        // A lost question whose first deep answer was wrong cannot have been a loss for the engine.
        val known = exam(15, 6).onEach { r ->
            if (r.get("state") == "failed") r.put("baseline", "completed").put("deep", "no")
        }
        assertTrue("GAIN PROVEN" in CausalReport.of(known))
        assertTrue("GAIN NOT PROVEN" in CausalReport.of(known.onEach { r ->
            if (r.get("state") == "failed") r.put("deep", "yes")
        }))
        assertEquals("GAIN NOT PROVEN", CausalReport.verdict(0, 6, 15, 15))
        assertEquals("HARM", CausalReport.verdict(0, 6, 15, 0))
        val silent = exam(15, 6).onEach { if (it.get("state") == "failed") it.put("calculated", JSONObject.NULL) }
        assertTrue("(counted as wrong): READS WELL" in CausalReport.of(silent))
        silent.last().put("calculated", "no")
        assertTrue("NOT PROVEN TO READ WELL" in CausalReport.of(silent))
    }

    @Test fun theSignTestAndTheVerdictFollowThePlan() {
        assertEquals(0.0625, CausalReport.twoSided(0, 5), 1e-12)
        assertEquals(1.0, CausalReport.twoSided(3, 6), 1e-12)
        assertEquals(listOf("GAIN PROVEN", "GAIN NOT PROVEN", "HARM"),
            listOf(CausalReport.verdict(9, 1, 0, 0), CausalReport.verdict(5, 0, 0, 0),
                CausalReport.verdict(1, 9, 0, 0)))
    }

    /** Answers every request on this computer with the next reply; the last one is used again. */
    private class Server(private vararg val replies: String) : AutoCloseable {
        val requests = AtomicInteger()
        private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val url = "http://127.0.0.1:${socket.localPort}/"

        init { thread(isDaemon = true) { runCatching { while (true) serve(socket.accept()) } } }

        private fun serve(client: java.net.Socket) = client.use {
            val input = it.getInputStream().buffered()
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
            val length = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
            repeat(length) { input.read() }
            val reply = replies[minOf(requests.getAndIncrement(), replies.lastIndex)]
            it.getOutputStream().apply { write(reply.toByteArray()); flush() }
        }

        override fun close() = socket.close()
    }

    private fun http(status: String, body: String, more: String = "") =
        "HTTP/1.1 $status\r\nContent-Length: ${body.length}\r\nConnection: close\r\n$more\r\n$body"
    private fun receipt(input: Long, cached: Long, output: Long, model: String = "deepseek-flash") =
        """{"model":"$model","usage":{"prompt_tokens":$input,"prompt_cache_hit_tokens":$cached,""" +
            """"completion_tokens":$output}}"""
    private fun send(client: OkHttpClient, url: String, most: Long? = 600) = client.newCall(Request.Builder().url(url)
        .post("x".repeat(400).toRequestBody()).apply { most?.let { tag(SpendBound::class.java, SpendBound(it)) } }
        .build()).execute().use { it.code }

    @Test fun oneBookingIsOneRequestOnTheNetworkEvenWhenTheServerAsksForARepeat() {
        for (status in listOf("503 Busy", "408 Slow", "421 Elsewhere", "500 No")) {
            Server(http(status, "", "Retry-After: 0\r\n"), http("200 OK", receipt(10, 0, 10))).use { server ->
                val purse = LivePurse(10_000)
                val code = runCatching { send(LiveMeter(purse).client(5), server.url) }.getOrNull()
                assertEquals(if (status == "503 Busy") null else status.take(3).toInt(), code)
                assertEquals(status, 1, server.requests.get())
                assertEquals(1, purse.requests)
                assertEquals(600, purse.spent)
            }
        }
    }

    @Test fun onlyAReceiptThatMakesSenseReplacesTheHighestCost() {
        fun spent(body: String): Long = Server(http("200 OK", body)).use { server ->
            LivePurse(10_000).also { send(LiveMeter(it).client(5), server.url) }.spent
        }
        assertTrue(spent(receipt(100, 0, 100)) in 1..599)
        listOf("not json", "{}", receipt(-5, 0, 10), receipt(100, 200, 10), receipt(100, -1, 10), receipt(100, 0, -9),
            receipt(401, 0, 10), receipt(100, 0, 10, "unknown")).forEach { assertEquals(it, 600, spent(it)) }
    }

    @Test fun aReceiptAboveTheBookingClosesThePurseForGood() {
        Server(http("200 OK", receipt(100, 0, 1_000_000))).use { server ->
            val purse = LivePurse(10_000_000)
            val client = LiveMeter(purse).client(5)
            send(client, server.url)
            assertTrue(purse.closed && purse.spent > 600 && purse.doubts.size == 1)
            assertThrows(IOException::class.java) { send(client, server.url) }
            assertEquals(1, server.requests.get())
        }
        val purse = LivePurse(1_000).apply { reserve(900); settle(900, -1_000) }
        assertTrue(purse.closed && purse.spent == 900L)
    }

    @Test fun manyRequestsAtOnceNeverPassTheLimit() {
        Server(http("500 No", "")).use { server ->
            val purse = LivePurse(2_000)
            val client = LiveMeter(purse).client(5)
            List(12) { thread { runCatching { send(client, server.url) } } }.forEach { it.join() }
            assertEquals(3, server.requests.get())
            assertEquals(1_800, purse.spent)
            val unpriced = LiveMeter(LivePurse(1_000)).client(5)
            assertThrows(IOException::class.java) { send(unpriced, server.url, most = null) }
            assertEquals(3, server.requests.get())
        }
    }

    private companion object { val HANG = Any() }
}
