package org.ecangi.agent.exam

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.RequestBody.Companion.toRequestBody
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger

/**
 * The one paid measurement the owner allowed: the old Eagle and the new one, the same questions in the same order, the
 * same model, the same time for an answer and the same money. Runs only in its own workflow. A question that met the
 * limit or a lost answer is marked void on that side; the report then compares only questions whole on both sides.
 */
class PaidComparisonTest {
    @Test fun theOwnersOnePaidMeasurement() {
        val key = System.getenv("DEEPSEEK_API_KEY").orEmpty().trim()
        assumeTrue("the paid measurement runs only in its own workflow", System.getenv("EAGLE_PAID_ONCE") == "1" &&
            key.isNotEmpty())
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Beirut"))
        val out = File(System.getenv("EAGLE_EXAM_OUT") ?: "build/eagle-exam").apply { mkdirs() }
        val limit = System.getenv("EAGLE_PAID_LIMIT_MICROS").orEmpty().toLong().also {
            require(it in 1..MOST_PER_SIDE) { "limit of one side" } }
        val cap = PaidCap(limit)
        val questions = order(ExamScenarios.select(System.getenv("EAGLE_EXAM_ONLY")))
        val rows = run(Plan(questions, System.getenv("EAGLE_EXAM_REPEATS").orEmpty().toInt(), cap), File(out, "work"),
            File(out, "free-1.json")) { lane, meter ->
            DeepSeekNativeProvider({ key }, client = lane.client(meter)) }
        assertTrue("nothing was measured", rows.length() > 0)
    }

    @Test fun everyGroupIsMetEarlySoThatMoneyRunningOutStaysFair() {
        val all = ExamScenarios.select("all,owner"); val order = order(all)
        assertEquals(all.toSet(), order.toSet()); assertEquals(all.size, order.size)
        val kinds = all.map(::kind).toSet()
        assertEquals(kinds, order.take(kinds.size).map(::kind).toSet())
    }

    @Test fun aQuestionTheLimitCutIsVoidAndNoFurtherOneIsAsked() {
        val dir = Files.createTempDirectory("paid").toFile()
        val questions = order(ExamScenarios.select("all")).take(12)
        val cap = PaidCap(1); val asked = AtomicInteger()
        val rows = run(Plan(questions, 1, cap), dir, File(dir, "r.json")) { lane, _ -> object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray,
                toolChoice: String): org.ecangi.agent.iaaa.ModelTurn {
                asked.incrementAndGet()
                lane.client(UsageMeter()).newCall(okhttp3.Request.Builder().url("http://127.0.0.1:9/").post("""{"model":"deepseek-flash","max_tokens":9}"""
                    .toRequestBody()).build()).execute().close()
                error("nothing may leave")
            } } }
        assertTrue(cap.closed); assertEquals(0, cap.spentMicros)
        assertTrue("${rows.length()} asked", rows.length() in 1..LANES)
        assertTrue((0 until rows.length()).all { rows.getJSONObject(it).getBoolean("void") })
        assertTrue(JSONObject(File(dir, "r.json").readText()).getJSONObject("cap").getBoolean("closed"))
    }

    private class Plan(val questions: List<ExamScenario>, val repeats: Int, val cap: PaidCap)

    private fun run(plan: Plan, work: File, report: File,
                    provider: (PaidCap.Lane, UsageMeter) -> LLMProvider): JSONArray {
        val cap = plan.cap; val rows = JSONArray(); val next = AtomicInteger()
        val all = (1..plan.repeats).flatMap { round -> plan.questions.map { round to it } }
        val until = System.currentTimeMillis() + ALL_MS
        runBlocking(Dispatchers.IO) {
            (1..LANES).map { async {
                while (!cap.closed && System.currentTimeMillis() < until) {
                    val (round, question) = all.getOrNull(next.getAndIncrement()) ?: break
                    val lane = cap.Lane()
                    val done = ExamHarness("unused", File(work, "$round"), TURN_MS) { meter -> provider(lane, meter) }
                        .run(question)
                    // Too slow an Eagle is a failure of Eagle, not of the service.
                    val void = lane.hurt && done.turns.none { it.error.orEmpty().startsWith("TIMEOUT") }
                    synchronized(rows) {
                        rows.put(FreeExamTest.row(done).put("round", round).put("void", void))
                        report.writeText(JSONObject().put("rows", rows).put("cap", cap.json()).put(
                            "app", System.getenv("EAGLE_MEASURED_APP").orEmpty())
                            .put("exam", System.getenv("EAGLE_MEASURING_EXAM").orEmpty()).toString(1))
                        println("PAID ${question.id} round $round void=$void at most ${cap.json()}")
                    }
                }
            } }.awaitAll()
        }
        return rows
    }

    private companion object {
        /** Both sides together stay below the three dollars he allowed, with room left for a price nobody foresaw. */
        const val MOST_PER_SIDE = 1_400_000L
        const val LANES = 3
        const val TURN_MS = 20 * 60_000L
        const val ALL_MS = 300 * 60_000L

        fun kind(s: ExamScenario): String = if (s.group == "owner") s.id.takeWhile { it.isLetter() } else s.group

        /** One of each kind in turn, always the same order. */
        fun order(all: List<ExamScenario>): List<ExamScenario> = all.groupBy(::kind).toSortedMap().values
            .flatMap { group -> group.mapIndexed { i, s -> i to s } }.sortedBy { it.first }.map { it.second }
    }
}
