package org.ecangi.agent.iaaa.metacog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.spend.SpendBound
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * The one paid comparison the owner approved on 2026-12-26 (3 US dollars at most). Plan, questions and pass conditions:
 * docs/PHASE15_LIVE_PLAN.md, written before the run. It runs only in the workflow "Phase 15 live comparison".
 */
class LiveThinkingExamTest {
    private class Question(json: JSONObject) {
        val id: String = json.getString("id")
        val set: String = json.getString("set")
        val type: String = json.getString("type")
        val truth: String = json.getString("truth")
        val text: String = json.getString("text")
        val rule: List<Int>? = json.optJSONArray("rule")?.let { r -> List(r.length()) { r.getInt(it) } }
    }

    private fun questions() = checkNotNull(javaClass.getResource("/metacog/live_questions.jsonl")).readText().lines()
        .filter { it.isNotBlank() }.map { Question(JSONObject(it)) }.shuffled(Random(1))

    private fun meets(rule: List<Int>, n: Int) = n % rule[0] == rule[1] && n % rule[2] == rule[3] && n >= rule[5] &&
        n.toString().sumOf { it.digitToInt() } == rule[4] && n.toString().first() != n.toString().last()

    /** Recalculates the conditions; it does not know the expected answer. */
    private fun checker(q: Question) = AnswerChecker { answer ->
        val n = answer.trim().trimEnd('.').toIntOrNull()
        q.rule?.takeIf { n == null || n in 0..LARGEST }?.let { rule ->
            val good = n != null && meets(rule, n) && (rule[5] until n).none { meets(rule, it) }
            Check(good, true, "conditions recalculated")
        }
    }

    private fun right(q: Question, answer: String?) = answer != null && AnswerKey.of(answer) == AnswerKey.of(q.truth)

    private fun row(q: Question, arm: String, answer: String?, sure: Boolean, calls: Int, note: String) = JSONObject()
        .put("id", q.id).put("set", q.set).put("type", q.type).put("arm", arm).put("answer", answer ?: JSONObject.NULL)
        .put("right", right(q, answer)).put("sure", sure).put("calls", calls).put("note", note)

    private suspend fun ask(q: Question, provider: LLMProvider, deep: LLMProvider): List<JSONObject> {
        val paths = ModelPaths(provider, q.text, "deepseek")
        val votes = List(VOTES) { paths.run(Strategy.DIRECT, it)?.answer }
        val top = votes.filterNotNull().groupBy { AnswerKey.of(it) }.values.maxByOrNull { it.size }?.first()
        val kind = if (q.set == "causal") TaskKind.CAUSAL else TaskKind.CALCULATION
        val f = MetacognitiveEngine(paths, checker(q)).solve(TaskProfile(kind, Stakes.NORMAL, q.rule != null))
        val state = DeepThinking().apply { escalate("exam") }
        val deepAnswer = withContext(state) { ModelPaths(deep, q.text, "deepseek").run(Strategy.DIRECT, 0)?.answer }
        val sure = f.verdict == Verdict.VERIFIED || f.verdict == Verdict.AGREED
        return listOf(row(q, "one", votes[0], votes[0] != null, 1, ""), row(q, "vote", top, top != null, VOTES, ""),
            row(q, "engine", f.answer, sure, f.paths.size, f.verdict.name),
            row(q, "deep", deepAnswer, deepAnswer != null, 1, state.achieved ?: "none"))
    }

    @Test fun `paid comparison`() {
        val key = System.getenv("DEEPSEEK_API_KEY").orEmpty().trim()
        assumeTrue("Only in its own workflow", System.getenv("EAGLE_LIVE_THINKING") == "1" && key.isNotEmpty())
        val out = File("build/thinking-live").apply { mkdirs() }
        val purse = Purse(LIMIT_MICROS)
        val provider = DeepSeekNativeProvider({ key }, client = purse.client(90))
        val deep = DeepSeekNativeProvider({ key }, client = purse.client(600))
        val gate = Semaphore(PARALLEL)
        val rows = runBlocking(Dispatchers.IO) {
            questions().map { q ->
                async {
                    gate.withPermit {
                        // Only questions that every method could answer are compared.
                        if (purse.closed) emptyList() else runCatching { ask(q, provider, deep) }.getOrElse {
                            println("${q.id}: ${it.javaClass.simpleName} ${it.message?.take(120)}"); emptyList()
                        }.takeIf { !purse.closed }.orEmpty()
                    }
                }
            }.awaitAll().flatten()
        }
        File(out, "rows.jsonl").writeText(rows.joinToString("\n"))
        val report = LiveReport.of(rows) + "\nspent at most ${SpendMeter.usd(purse.spent)} in " +
            "${purse.requests} requests, limit reached: ${purse.closed}"
        File(out, "report.txt").writeText(report)
        println(report)
        assertTrue("No question was answered", rows.isNotEmpty())
    }

    @Test fun `the questions have the published or recalculated answers`() {
        val all = questions()
        assertEquals(all.size, all.map { it.id }.toSet().size)
        all.filter { it.rule != null }.forEach { q ->
            val rule = checkNotNull(q.rule)
            assertEquals(q.id, q.truth.toInt(), (rule[5]..LARGEST).first { meets(rule, it) })
        }
        assertTrue(all.filter { it.set == "causal" }.all { it.truth == "yes" || it.truth == "no" })
    }

    @Test fun `no request leaves that could pass the limit`() {
        val purse = Purse(1_000)
        purse.reserve(600)
        assertThrows(IOException::class.java) { purse.reserve(600) }
        assertTrue(purse.closed)
        assertEquals(600, purse.spent)
    }

    private companion object {
        const val VOTES = 5
        const val PARALLEL = 8
        const val LARGEST = 9_999
        /** Ten cents below what he approved. */
        const val LIMIT_MICROS = 2_900_000L
    }
}

/** Every request is booked at the most it can cost before it leaves, and corrected when its real use is known. */
internal class Purse(private val limit: Long) : Interceptor {
    @Volatile var spent = 0L
        private set
    @Volatile var closed = false
        private set
    var requests = 0
        private set

    @Synchronized fun reserve(most: Long) {
        if (closed || spent + most > limit) {
            closed = true
            throw IOException("Limit of the paid comparison")
        }
        spent += most
        requests++
    }

    @Synchronized private fun correct(most: Long, real: Long) { spent += real - most }

    override fun intercept(chain: Interceptor.Chain): Response {
        val most = chain.request().tag(SpendBound::class.java)?.micros ?: throw IOException("No price for this request")
        reserve(most)
        val response = chain.proceed(chain.request())
        // Without a readable use the highest possible cost stays booked.
        runCatching {
            val body = JSONObject(response.peekBody(8_000_000).string())
            val u = body.getJSONObject("usage")
            SpendMeter.costMicros(body.getString("model"), Instant.now(), u.getLong("prompt_tokens"),
                u.optLong("prompt_cache_hit_tokens"), u.getLong("completion_tokens"))?.let { correct(most, it) }
        }
        return response
    }

    fun client(seconds: Long): OkHttpClient = OkHttpClient.Builder().addInterceptor(this)
        .retryOnConnectionFailure(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(seconds, TimeUnit.SECONDS)
        .callTimeout(seconds + 30, TimeUnit.SECONDS).build()
}

internal object LiveReport {
    private val ARMS = listOf("one", "vote", "deep", "engine")

    fun of(rows: List<JSONObject>): String = listOf("causal", "number", "all").joinToString("\n") { set ->
        val here = rows.filter { set == "all" || it.getString("set") == set }
        val lines = ARMS.map { arm -> line(arm, here.filter { it.getString("arm") == arm }) }
        val pairs = (ARMS - "engine").map { "  engine against $it: " + sign(here, it) }
        (listOf("[$set]") + lines + pairs).joinToString("\n")
    }

    private fun line(arm: String, rows: List<JSONObject>): String {
        val n = rows.size.coerceAtLeast(1)
        val sure = rows.filter { it.getBoolean("sure") }
        val wrong = sure.count { !it.getBoolean("right") }
        return "  %-7s n %d | right %.3f | says sure %d | wrong when sure %d (%.3f) | calls %.2f".format(Locale.ROOT, arm,
            rows.size, rows.count { it.getBoolean("right") }.toDouble() / n, sure.size, wrong,
            wrong.toDouble() / sure.size.coerceAtLeast(1), rows.sumOf { it.getInt("calls") }.toDouble() / n)
    }

    /** Exact two-sided sign test on the questions where only one of the two is right. */
    private fun sign(rows: List<JSONObject>, other: String): String {
        val by = rows.groupBy { it.getString("id") }.values
            .map { q -> q.associate { it.getString("arm") to it.getBoolean("right") } }
        val better = by.count { it["engine"] == true && it[other] == false }
        val worse = by.count { it["engine"] == false && it[other] == true }
        return "better $better, worse $worse, p %.4f".format(Locale.ROOT, twoSided(minOf(better, worse), better + worse))
    }

    fun twoSided(few: Int, n: Int): Double {
        var term = Math.pow(0.5, n.toDouble())
        var sum = term
        for (k in 1..few) { term *= (n - k + 1).toDouble() / k; sum += term }
        return minOf(1.0, 2 * sum)
    }
}
