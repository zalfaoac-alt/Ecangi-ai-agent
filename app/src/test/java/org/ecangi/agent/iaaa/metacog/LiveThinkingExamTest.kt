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
import okhttp3.Request
import okhttp3.Response
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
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

    private class Arm(purse: Purse, key: String, val name: String, seconds: Long) {
        val meter = ArmMeter(purse)
        val provider = DeepSeekNativeProvider({ key }, client = meter.client(seconds))
    }

    /** One finished or missing result. Every planned question gives one row for every method, whatever happens. */
    private class Row(val q: Question, val arm: String, val state: String, val answer: String?, val sure: Boolean,
                      val calls: Int, val note: String)

    private fun json(r: Row) = JSONObject().put("id", r.q.id).put("set", r.q.set).put("type", r.q.type)
        .put("arm", r.arm).put("state", r.state).put("answer", r.answer ?: JSONObject.NULL)
        .put("right", right(r.q, r.answer)).put("sure", r.sure).put("calls", r.calls).put("note", r.note)

    /**
     * "missing": the money ran out before this method had its calls. "failed": the network or the service failed.
     * A method that had all its calls keeps its result, even if another request closed the purse meanwhile.
     */
    private fun without(q: Question, arm: String, purse: Purse) =
        Row(q, arm, if (purse.closed) "missing" else "failed", null, false, 0, "")

    private fun simple(q: Question, arm: String, answer: String?, calls: Int, note: String = "") =
        Row(q, arm, if (answer == null) "abstained" else "completed", answer, answer != null, calls, note)

    private suspend fun ask(q: Question, arms: Map<String, Arm>, purse: Purse, write: (JSONObject) -> Unit) {
        fun paths(arm: String) = ModelPaths(arms.getValue(arm).provider, q.text, "deepseek")
        val votes = ArrayList<Result<PathAnswer?>>()
        for (i in 0 until VOTES) {
            val vote = runCatching { paths("vote").run(Strategy.DIRECT, i) }
            votes += vote
            if (i == 0) write(json(vote.fold({ simple(q, "one", it?.answer, 1) }, { without(q, "one", purse) })))
        }
        write(json(voteRow(q, votes, purse)))
        write(json(engineRow(q, paths("engine"), purse)))
        write(json(runCatching {
            val state = DeepThinking().apply { escalate("exam") }
            val answer = withContext(state) { paths("deep").run(Strategy.DIRECT, 0)?.answer }
            simple(q, "deep", answer, 1, state.achieved ?: "none")
        }.getOrElse { without(q, "deep", purse) }))
    }

    private fun voteRow(q: Question, votes: List<Result<PathAnswer?>>, purse: Purse): Row {
        val answers = votes.mapNotNull { it.getOrNull()?.answer }
        val top = answers.groupBy { AnswerKey.of(it) }.values.maxByOrNull { it.size }?.first()
        return if (votes.any { it.isFailure }) without(q, "vote", purse) else simple(q, "vote", top, VOTES)
    }

    private suspend fun engineRow(q: Question, paths: ModelPaths, purse: Purse): Row {
        var refused = false
        val runner = PathRunner { strategy, attempt ->
            runCatching { paths.run(strategy, attempt) }.onFailure { if (purse.closed) refused = true }.getOrNull()
        }
        val kind = if (q.set == "causal") TaskKind.CAUSAL else TaskKind.CALCULATION
        val f = MetacognitiveEngine(runner, checker(q)).solve(TaskProfile(kind, Stakes.NORMAL, q.rule != null))
        val sure = f.verdict == Verdict.VERIFIED || f.verdict == Verdict.AGREED
        return if (refused && !sure) without(q, "engine", purse)
        else Row(q, "engine", if (sure) "completed" else "abstained", f.answer, sure, f.paths.size, f.verdict.name)
    }

    @Test fun `paid comparison`() {
        val key = System.getenv("DEEPSEEK_API_KEY").orEmpty().trim()
        assumeTrue("Only in its own workflow", System.getenv("EAGLE_LIVE_THINKING") == "1" && key.isNotEmpty())
        val out = File("build/thinking-live").apply { mkdirs() }
        val file = File(out, "rows.jsonl")
        val purse = Purse(LIMIT_MICROS)
        val arms = listOf(Arm(purse, key, "vote", 90), Arm(purse, key, "engine", 90), Arm(purse, key, "deep", 600))
            .associateBy { it.name }
        val rows = java.util.Collections.synchronizedList(ArrayList<JSONObject>())
        val write = { r: JSONObject -> synchronized(rows) { rows.add(r); file.appendText("$r\n") } }
        val gate = Semaphore(PARALLEL)
        val planned = questions()
        runBlocking(Dispatchers.IO) {
            planned.map { q -> async { gate.withPermit { ask(q, arms, purse, write) } } }.awaitAll()
        }
        val cost = arms.values.joinToString("\n") { "  cost ${it.name}: ${it.meter}" }
        val report = LiveReport.of(rows, planned.size) + "\n[cost]\n$cost\nbooked in all ${SpendMeter.usd(purse.spent)} in " +
            "${purse.requests} requests, limit reached: ${purse.closed}"
        File(out, "report.txt").writeText(report)
        println(report)
        assertEquals("Every question needs a row for every method", planned.size * 4, rows.size)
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

    @Test fun `a request that gets lost stays booked for its method`() {
        val purse = Purse(1_000_000)
        val meter = ArmMeter(purse)
        val request = Request.Builder().url("http://127.0.0.1:1/").tag(SpendBound::class.java, SpendBound(600)).build()
        assertThrows(IOException::class.java) { meter.client(1).newCall(request).execute() }
        assertEquals(600, purse.spent)
        assertTrue("$meter", "$meter".startsWith("1 requests") && "0.0006" in "$meter")
    }

    @Test fun `finished results survive when the purse closes`() = runBlocking {
        val q = questions().first { it.set == "causal" }
        val purse = Purse(10)
        val good = Result.success<PathAnswer?>(PathAnswer(q.truth, "m"))
        assertThrows(IOException::class.java) { purse.reserve(11) }
        assertEquals("completed", voteRow(q, List(5) { good }, purse).state)
        assertEquals("missing", voteRow(q, List(4) { good } + Result.failure(IOException("x")), purse).state)
        assertEquals("failed", voteRow(q, listOf(Result.failure(IOException("x"))), Purse(10)).state)
        assertEquals("missing", without(q, "engine", purse).state)
    }

    @Test fun `the report keeps missing and unsure results apart`() {
        fun r(id: String, arm: String, state: String, right: Boolean) = JSONObject().put("id", id).put("set", "causal")
            .put("arm", arm).put("state", state).put("right", right).put("sure", state == "completed").put("calls", 1)
        val rows = listOf("one", "vote", "deep").flatMap { listOf(r("a", it, "completed", false), r("b", it, "completed", true)) } +
            r("a", "engine", "abstained", true) + r("b", "engine", "missing", false)
        val text = LiveReport.of(rows, 2)
        assertTrue(text, "engine against one on 1 common: better 1, worse 0" in text)
        assertTrue(text, "sure 0, not sure 1, failed 0, missing 1 | right 1 (0.500 of planned)" in text)
        assertEquals(0.0625, LiveReport.twoSided(0, 5), 1e-12)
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
internal class Purse(private val limit: Long) {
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

    @Synchronized fun correct(most: Long, real: Long) { spent += real - most }
}

/** The calls of one method. No repeats and no redirects, so one booking is one request on the network. */
internal class ArmMeter(private val purse: Purse) : Interceptor {
    private val models = sortedSetOf<String>()
    private var calls = 0
    private var input = 0L
    private var output = 0L
    private var micros = 0L

    override fun intercept(chain: Interceptor.Chain): Response {
        val most = chain.request().tag(SpendBound::class.java)?.micros ?: throw IOException("No price for this request")
        purse.reserve(most)
        // Booked for this method before it leaves, so a lost request is counted as well.
        synchronized(this) { calls++; micros += most }
        val response = chain.proceed(chain.request())
        // Without a readable use the highest possible cost stays booked.
        val real = runCatching { read(JSONObject(response.peekBody(8_000_000).string())) }.getOrNull()
        if (real != null) {
            purse.correct(most, real)
            synchronized(this) { micros += real - most }
        }
        return response
    }

    @Synchronized private fun read(body: JSONObject): Long? {
        val u = body.getJSONObject("usage")
        val model = body.getString("model")
        val real = SpendMeter.costMicros(model, Instant.now(), u.getLong("prompt_tokens"),
            u.optLong("prompt_cache_hit_tokens"), u.getLong("completion_tokens"))
        models += model
        input += u.getLong("prompt_tokens")
        output += u.getLong("completion_tokens")
        return real
    }

    fun client(seconds: Long): OkHttpClient = OkHttpClient.Builder().addInterceptor(this)
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(seconds, TimeUnit.SECONDS)
        .callTimeout(seconds + 30, TimeUnit.SECONDS).build()

    @Synchronized override fun toString() = "$calls requests, $input tokens in, $output out, " +
        "$" + "%.4f".format(Locale.ROOT, micros / 1e6) + ", models $models"
}

internal object LiveReport {
    private val ARMS = listOf("one", "vote", "deep", "engine")
    private val UNFINISHED = setOf("missing", "failed")

    fun of(rows: List<JSONObject>, planned: Int): String = listOf("causal", "number", "all").joinToString("\n") { set ->
        val here = rows.filter { set == "all" || it.getString("set") == set }
        // Only questions for which every method got its calls are compared; the rest is shown as missing.
        val common = here.groupBy { it.getString("id") }.values
            .filter { q -> q.size == ARMS.size && q.none { it.getString("state") in UNFINISHED } }
        val lines = ARMS.map { arm -> line(arm, here.filter { it.getString("arm") == arm }) }
        val pairs = (ARMS - "engine").map { "  engine against $it on ${common.size} common: " + pair(common, it) }
        (listOf("[$set]" + if (set == "all") " planned $planned" else "") + lines + pairs).joinToString("\n")
    }

    private fun line(arm: String, rows: List<JSONObject>): String {
        fun state(s: String) = rows.count { it.getString("state") == s }
        val sure = rows.filter { it.getBoolean("sure") }
        val wrong = sure.count { !it.getBoolean("right") }
        val right = rows.count { it.getBoolean("right") }
        val got = state("completed") + state("abstained")
        return "  %-7s planned %d, sure %d, not sure %d, ".format(Locale.ROOT,
            arm, rows.size, state("completed"), state("abstained")) +
            "failed %d, missing %d | right %d (%.3f of planned)".format(Locale.ROOT,
                state("failed"), state("missing"), right, share(right, rows.size)) +
            " | wrong when sure %d of %d (%.3f)".format(Locale.ROOT, wrong, sure.size, share(wrong, sure.size)) +
            " | calls %.2f".format(Locale.ROOT, share(rows.sumOf { it.getInt("calls") }, got))
    }

    private fun share(part: Int, of: Int) = part.toDouble() / of.coerceAtLeast(1)

    /** Difference in right answers with its 95 % interval, and the exact two-sided sign test. */
    private fun pair(common: List<List<JSONObject>>, other: String): String {
        val by = common.map { q -> q.associate { it.getString("arm") to it.getBoolean("right") } }
        val better = by.count { it["engine"] == true && it[other] == false }
        val worse = by.count { it["engine"] == false && it[other] == true }
        val n = by.size.coerceAtLeast(1).toDouble()
        val difference = (better - worse) / n
        val spread = 1.96 * Math.sqrt((better + worse - (better - worse) * (better - worse) / n).coerceAtLeast(0.0)) / n
        return "better %d, worse %d, difference %.3f (%.3f to %.3f), p %.4f".format(Locale.ROOT, better, worse,
            difference, difference - spread, difference + spread, twoSided(minOf(better, worse), better + worse))
    }

    fun twoSided(few: Int, n: Int): Double {
        var term = Math.pow(0.5, n.toDouble())
        var sum = term
        for (k in 1..few) { term *= (n - k + 1).toDouble() / k; sum += term }
        return minOf(1.0, 2 * sum)
    }
}
