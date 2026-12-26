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
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.spend.SpendBound
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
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

/**
 * The second paid comparison, approved by the owner on 2026-12-26: 300 questions, once, at most 3 US dollars.
 * Plan and pass conditions, written before the run: docs/phase15-v2-live/PLAN.md. It runs only in its own workflow.
 */
class LiveCausalExamTest {
    internal class Question(json: JSONObject) {
        val id: String = json.getString("id")
        val type: String = json.getString("type")
        val graph: String = json.getString("graph")
        val truth: String = json.getString("truth")
        val text: String = json.getString("text")
    }

    private fun lines(name: String) = checkNotNull(javaClass.getResource("/metacog/$name")).readText().lines()
        .filter { it.isNotBlank() }.map(::JSONObject)

    private fun questions() = lines("live_questions_2.jsonl").map(::Question).sortedBy { it.id.hashCode() }

    /** Keeps what the model really said and whether the call itself failed; the engine only sees "no answer". */
    private class Heard(private val inner: LLMProvider) : LLMProvider {
        val replies = ArrayList<String?>()
        var broken = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn = try {
            inner.complete(messages, tools, toolChoice).also { replies += it.content }
        } catch (e: IOException) {
            broken++
            throw e
        }
    }

    /**
     * Both methods share the first deep answer: it is what Eagle does today, and what the engine starts from. So a
     * difference between them can only come from the calculator and the one further deep path that it causes.
     */
    private suspend fun ask(q: Question, fast: LLMProvider, strong: LLMProvider): JSONObject {
        val reader = Heard(fast)
        val deep = Heard(strong)
        val levels = ArrayList<String>()
        val path = DeepPath { question ->
            val state = DeepThinking().apply { escalate("exam") }
            withContext(state) { ModelDeepPath(deep, "deepseek").answer(question) }
                .also { levels += state.achieved ?: "none" }
        }
        val found = DeepCausalEngine(ModelCausalReader(reader), path, timeoutMs = WAIT_MS).solve(q.text)
        val answers = deep.replies.map(::plain)
        return JSONObject().put("id", q.id).put("type", q.type).put("graph", q.graph).put("truth", q.truth)
            .put("state", if (reader.broken + deep.broken > 0) "failed" else "completed")
            .put("deep", answers.firstOrNull() ?: JSONObject.NULL)
            .put("second", answers.getOrNull(1) ?: JSONObject.NULL)
            .put("engine", found.answer ?: JSONObject.NULL)
            .put("calculated", found.calculation ?: JSONObject.NULL)
            .put("verdict", found.verdict.name).put("disagreement", found.disagreement)
            .put("levels", JSONArray(levels)).put("form", JSONArray(reader.replies))
            .put("said", JSONArray(deep.replies))
    }

    /** "Yes." is an answer for a person, so it counts for deep thinking even where the engine is stricter. */
    private fun plain(reply: String?): String? =
        ModelPaths.parse(reply, "deepseek")?.answer?.lowercase()?.let { Regex("^(yes|no)\\b").find(it)?.value }

    @Test fun `paid comparison`() {
        val key = System.getenv("DEEPSEEK_API_KEY").orEmpty().trim()
        assumeTrue("Only in its own workflow", System.getenv("EAGLE_LIVE_CAUSAL") == "1" && key.isNotEmpty())
        val out = File("build/causal-live").apply { mkdirs() }
        val file = File(out, "rows.jsonl")
        val purse = LivePurse(LIMIT_MICROS)
        val meters = listOf(LiveMeter(purse), LiveMeter(purse))
        val fast = DeepSeekNativeProvider({ key }, client = meters[0].client(90))
        val strong = DeepSeekNativeProvider({ key }, client = meters[1].client(600))
        val rows = ArrayList<JSONObject>()
        val gate = Semaphore(PARALLEL)
        val planned = questions()
        runBlocking(Dispatchers.IO) {
            planned.map { q ->
                async {
                    gate.withPermit {
                        val row = ask(q, fast, strong)
                        synchronized(rows) { rows += row; file.appendText("$row\n") }
                    }
                }
            }.awaitAll()
        }
        val report = CausalReport.of(rows) + "\nreader: ${meters[0]}\ndeep: ${meters[1]}\nbooked in all " +
            "${SpendMeter.usd(purse.spent)} in ${purse.requests} requests, limit reached: ${purse.closed}"
        File(out, "report.txt").writeText(report)
        println(report)
        assertEquals("Every question needs a row", planned.size, rows.size)
    }

    @Test fun `three hundred new questions, half yes and half no in every type`() {
        val all = questions()
        assertEquals(300, all.map { it.id }.toSet().size)
        all.groupBy { it.type }.also { assertEquals(10, it.size) }.values.forEach { type ->
            assertEquals(mapOf("yes" to 15, "no" to 15), type.groupingBy { it.truth }.eachCount())
        }
        val first = lines("live_questions_1.txt").map { it.getString("id") }.toSet()
        assertTrue(all.none { it.id in first })
    }

    private class Script(private val replies: List<String?>) : LLMProvider {
        private var at = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            ModelTurn(replies[at++] ?: throw IOException("gone"))
    }

    private val question = Question(JSONObject().put("id", "x").put("type", "ate").put("graph", "g").put("truth", "no")
        .put("text", ModelCausalReader.EXAMPLES[0].first))
    private val form = ModelCausalReader.EXAMPLES[0].second
    private fun says(answer: String) = """{"answer":"$answer","assumptions":[]}"""
    private fun row(form: String?, vararg deep: String?) =
        runBlocking { ask(question, Script(listOf(form)), Script(deep.toList())) }

    @Test fun `the calculator can correct a wrong deep answer only with a second path`() {
        val corrected = row(form, says("yes"), says("no"))
        val seen = listOf("deep", "second", "engine", "calculated").map(corrected::get)
        assertEquals(listOf("yes", "no", "no", "no"), seen)
        val outvoted = row(form, says("yes"), says("yes"))
        assertEquals("yes", outvoted.get("engine"))
        assertTrue(outvoted.getBoolean("disagreement"))
        val agreed = row(form, says("no"))
        assertEquals(JSONObject.NULL, agreed.get("second"))
        assertEquals("completed", agreed.get("state"))
    }

    @Test fun `an answer with a full stop still counts for deep thinking`() {
        assertEquals("yes", row(form, says("Yes."), says("no")).get("deep"))
        assertEquals("no", row("no form", says("No, it does not")).get("deep"))
    }

    @Test fun `without a usable form the engine gives today's answer`() {
        val r = row("I cannot do that", says("yes"))
        assertEquals(listOf("yes", "yes", JSONObject.NULL), listOf("deep", "engine", "calculated").map(r::get))
        assertEquals("I cannot do that", r.getJSONArray("form").getString(0))
    }

    @Test fun `a lost call is shown as failed and not as a wrong answer`() {
        assertEquals("failed", row(form, null).get("state"))
        assertEquals("failed", row(null, says("no")).get("state"))
        val text = CausalReport.of(listOf(row(form, null), row(form, says("yes"), says("no"))))
        assertTrue(text, "planned 2, compared 1, failed 1" in text)
        assertTrue(text, "better 1, worse 0" in text)
    }

    @Test fun `the sign test and the verdict follow the plan`() {
        assertEquals(0.0625, CausalReport.twoSided(0, 5), 1e-12)
        assertEquals(1.0, CausalReport.twoSided(3, 6), 1e-12)
        assertEquals("GAIN PROVEN", CausalReport.verdict(9, 1))
        assertEquals("GAIN NOT PROVEN", CausalReport.verdict(5, 0))
        assertEquals("HARM", CausalReport.verdict(1, 9))
    }

    @Test fun `no request leaves that could pass the limit and a lost one stays booked`() {
        val purse = LivePurse(1_000)
        val meter = LiveMeter(purse)
        val request = Request.Builder().url("http://127.0.0.1:1/").tag(SpendBound::class.java, SpendBound(600)).build()
        assertThrows(IOException::class.java) { meter.client(1).newCall(request).execute() }
        assertEquals(600, purse.spent)
        assertThrows(IOException::class.java) { purse.reserve(600) }
        assertTrue(purse.closed)
        val unpriced = Request.Builder().url("http://127.0.0.1:1/").build()
        assertThrows(IOException::class.java) { LiveMeter(LivePurse(1_000)).client(1).newCall(unpriced).execute() }
    }

    private companion object {
        const val PARALLEL = 6
        const val WAIT_MS = 1_300_000L
        /** Ten cents below what the owner approved. */
        const val LIMIT_MICROS = 2_900_000L
    }
}

/** Every request is booked at the most it can cost before it leaves, and corrected when its real use is known. */
internal class LivePurse(private val limit: Long) {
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
internal class LiveMeter(private val purse: LivePurse) : Interceptor {
    private val models = sortedSetOf<String>()
    private var calls = 0
    private var micros = 0L

    override fun intercept(chain: Interceptor.Chain): Response {
        val most = chain.request().tag(SpendBound::class.java)?.micros ?: throw IOException("No price for this request")
        purse.reserve(most)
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
        val use = body.getJSONObject("usage")
        val model = body.getString("model")
        models += model
        return SpendMeter.costMicros(model, Instant.now(), use.getLong("prompt_tokens"),
            use.optLong("prompt_cache_hit_tokens"), use.getLong("completion_tokens"))
    }

    fun client(seconds: Long): OkHttpClient = OkHttpClient.Builder().addInterceptor(this)
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(seconds, TimeUnit.SECONDS)
        .callTimeout(seconds + 30, TimeUnit.SECONDS).build()

    @Synchronized override fun toString() =
        "$calls requests, $" + "%.4f".format(Locale.ROOT, micros / 1e6) + ", models $models"
}

/** The table and the verdict of the plan, from the rows alone. */
internal object CausalReport {
    private const val SURE = 0.05
    private const val READS_WELL = 0.95

    fun of(rows: List<JSONObject>): String {
        val whole = rows.filter { it.getString("state") == "completed" }
        val types = rows.map { it.getString("type") }.distinct().sorted()
        val better = whole.count { right(it, "engine") && !right(it, "deep") }
        val worse = whole.count { !right(it, "engine") && right(it, "deep") }
        val calculated = whole.filter { it.get("calculated") is String }
        val good = calculated.count { right(it, "calculated") }
        val quiet = whole.filter { it.getString("verdict") == "AGREED" && !it.getBoolean("disagreement") }
        val fast = whole.count { r ->
            r.getJSONArray("levels").let { l -> (0 until l.length()).any { l.get(it) != "deep" } }
        }
        val split = whole.filter { it.getBoolean("disagreement") }
        return listOf("planned ${rows.size}, compared ${whole.size}, failed ${rows.size - whole.size}, " +
            "deep answers that fell back to the fast model $fast", line("all", whole)).plus(
            types.map { t -> line(t, whole.filter { it.getString("type") == t }) }).plus(listOf(
            "engine against deep: better $better, worse $worse, p %.4f: ".format(Locale.ROOT,
                twoSided(minOf(better, worse), better + worse)) + verdict(better, worse),
            "calculator gave an answer to ${calculated.size}, right $good (${share(good, calculated.size)}): " +
                if (good >= READS_WELL * calculated.size && calculated.isNotEmpty()) "READS WELL"
                else "DOES NOT READ WELL",
            "agreed at once ${quiet.size}, right ${quiet.count { right(it, "engine") }}; disagreed ${split.size}, " +
                "right ${split.count { right(it, "engine") }}"
        )).joinToString("\n")
    }

    private fun right(row: JSONObject, method: String) = row.get(method) == row.getString("truth")

    private fun line(name: String, rows: List<JSONObject>) =
        "%-18s %3d questions | deep right %3d | engine right %3d | ".format(Locale.ROOT, name, rows.size,
            rows.count { right(it, "deep") }, rows.count { right(it, "engine") }) +
        "calculator right ${rows.count { right(it, "calculated") }}, " +
        "wrong ${rows.count { it.get("calculated") is String && !right(it, "calculated") }}, " +
        "no answer ${rows.count { it.get("calculated") !is String }}"

    private fun share(part: Int, of: Int) = "%.3f".format(Locale.ROOT, part.toDouble() / of.coerceAtLeast(1))

    fun verdict(better: Int, worse: Int): String = when {
        twoSided(minOf(better, worse), better + worse) >= SURE -> "GAIN NOT PROVEN"
        better > worse -> "GAIN PROVEN"
        else -> "HARM"
    }

    fun twoSided(few: Int, n: Int): Double {
        var term = Math.pow(0.5, n.toDouble())
        var sum = term
        for (k in 1..few) { term *= (n - k + 1).toDouble() / k; sum += term }
        return minOf(1.0, 2 * sum)
    }
}
