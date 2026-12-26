package org.ecangi.agent.iaaa.metacog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.spend.SpendBound
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit

/** The parts of the second paid comparison. Plan, written before the run: docs/phase15-v2-live/PLAN.md. */
internal class LiveQuestion(json: JSONObject) {
    val id: String = json.getString("id")
    val type: String = json.getString("type")
    val graph: String = json.getString("graph")
    val truth: String = json.getString("truth")
    val text: String = json.getString("text")

    companion object {
        fun lines(name: String): List<JSONObject> =
            checkNotNull(LiveQuestion::class.java.getResource("/metacog/$name")).readText().lines()
                .filter { it.isNotBlank() }.map(::JSONObject)

        fun all(): List<LiveQuestion> =
            lines("live_questions_2.jsonl").map(::LiveQuestion).sortedBy { it.id.hashCode() }
    }
}

/**
 * Keeps what the model really said. A call that fails for any reason, a time limit included, is noted and repeated
 * once; the repeat is a new call with its own booking. After a second failure the engine only sees "no answer", so the
 * note is what tells a lost call from a model that gave no answer.
 */
internal class Heard(private val inner: LLMProvider, private val pauseMs: Long) : LLMProvider {
    val replies = ArrayList<String?>()
    val troubles = ArrayList<String>()
    var lost = 0
        private set

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
        // Whatever ends this without a reply is a lost call, also a time limit that falls into the pause.
        val turn = runCatching {
            once(messages, tools, toolChoice).getOrElse { error ->
                if (error is CancellationException) throw error
                delay(pauseMs)
                once(messages, tools, toolChoice).getOrThrow()
            }
        }.onFailure { lost++ }.getOrThrow()
        replies += turn.content
        if (turn.finishReason == "length") troubles += "cut off"
        return turn
    }

    private suspend fun once(messages: JSONArray, tools: JSONArray, toolChoice: String): Result<ModelTurn> =
        runCatching { inner.complete(messages, tools, toolChoice) }
            .onFailure { troubles += it.javaClass.simpleName + ": " + it.message.orEmpty().take(160) }
}

/**
 * Both methods share the first deep answer, read in the same way: it is what Eagle does today, and what the engine
 * starts from. So a difference between them can only come from the calculator and the one further deep path it causes.
 */
internal class LiveCausalExam(private val fast: LLMProvider, private val strong: LLMProvider,
                              private val pauseMs: Long = 20_000, private val waitMs: Long = 1_400_000) {
    suspend fun ask(q: LiveQuestion): JSONObject {
        val reader = Heard(fast, pauseMs)
        val deep = Heard(strong, pauseMs)
        val levels = ArrayList<String>()
        val answers = ArrayList<String?>()
        val path = DeepPath { question ->
            val state = DeepThinking().apply { escalate("exam") }
            val said = withContext(state) { ModelDeepPath(deep, "deepseek").answer(question) }
            levels += state.achieved ?: "none"
            plain(said).also { answers += it }
        }
        val found = DeepCausalEngine(ModelCausalReader(reader), path, timeoutMs = waitMs).solve(q.text)
        val baseline = answers.isNotEmpty()
        return JSONObject().put("id", q.id).put("type", q.type).put("graph", q.graph).put("truth", q.truth)
            .put("state", if (reader.lost + deep.lost > 0 || !baseline) "failed" else "completed")
            .put("baseline", if (baseline) "completed" else "failed")
            .put("deep", answers.firstOrNull() ?: JSONObject.NULL)
            .put("second", answers.getOrNull(1) ?: JSONObject.NULL)
            .put("engine", found.answer ?: JSONObject.NULL)
            .put("calculated", found.calculation ?: JSONObject.NULL)
            .put("verdict", found.verdict.name).put("disagreement", found.disagreement)
            .put("levels", JSONArray(levels)).put("form", JSONArray(reader.replies))
            .put("said", JSONArray(deep.replies)).put("troubles", JSONArray(reader.troubles + deep.troubles))
    }

    companion object {
        private val WORD = Regex("^(yes|no)\\b")

        /** "Yes." is a yes for a person. The same reading for both methods. */
        fun plain(answer: String?): String? = answer?.trim()?.lowercase()?.let { WORD.find(it)?.value }
    }
}

/** Books every request at the most it can cost before it leaves. Any doubt keeps the highest cost or closes it. */
internal class LivePurse(private val limit: Long) {
    @Volatile var spent = 0L
        private set
    @Volatile var closed = false
        private set
    var requests = 0
        private set
    val doubts = ArrayList<String>()

    @Synchronized fun reserve(most: Long) {
        if (closed || most <= 0 || most > limit - spent) {
            closed = true
            throw IOException("Limit of the paid comparison")
        }
        spent += most
        requests++
    }

    /** Puts the real cost in the place of one booking. A cost above the booking means the prices here are wrong. */
    @Synchronized fun settle(most: Long, real: Long): Boolean {
        if (real in 0..most) {
            spent += real - most
            return true
        }
        doubts += "receipt $real for a booking of $most"
        spent += maxOf(0, real - most)
        closed = true
        return false
    }
}

/**
 * The calls of one method. The booking happens on the network side, so it counts what really leaves: OkHttp can repeat
 * a request by itself (503 with "Retry-After: 0") even with its repeats switched off. Such a repeat is refused.
 */
internal class LiveMeter(private val purse: LivePurse) {
    private val models = sortedSetOf<String>()
    private val sent = WeakHashMap<Call, Long>()
    private var calls = 0
    private var read = 0
    private var micros = 0L

    private val booking = Interceptor { chain ->
        val most = chain.request().tag(SpendBound::class.java)?.micros ?: throw IOException("No price for this request")
        synchronized(this) {
            if (chain.call() in sent) throw IOException("A repeated request was refused")
            purse.reserve(most)
            sent[chain.call()] = most
            calls++
            micros += most
        }
        chain.proceed(chain.request())
    }

    private val receipt = Interceptor { chain ->
        val response = chain.proceed(chain.request())
        val most = synchronized(this) { sent[chain.call()] }
        // Without a receipt that makes sense the highest possible cost stays booked.
        val real = runCatching { read(JSONObject(response.peekBody(MOST_BYTES).string()), chain.request()) }.getOrNull()
        synchronized(this) {
            if (most != null && real != null && purse.settle(most, real)) {
                micros += real - most
                read++
            }
        }
        response
    }

    /** Null for anything that a true receipt cannot say. */
    private fun read(body: JSONObject, request: Request): Long? {
        val use = body.getJSONObject("usage")
        val model = body.getString("model")
        val (input, cached, output) = listOf("prompt_tokens", "prompt_cache_hit_tokens", "completion_tokens")
            .map { if (use.has(it)) use.getLong(it) else if (it == "prompt_cache_hit_tokens") 0L else return null }
        // A token is never shorter than one byte.
        val possible = input in 1..(request.body?.contentLength() ?: 0L) && cached in 0..input && output >= 0
        if (possible) synchronized(this) { models += model }
        return if (possible) SpendMeter.costMicros(model, Instant.now(), input, cached, output) else null
    }

    fun client(seconds: Long): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(receipt).addNetworkInterceptor(booking)
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(seconds, TimeUnit.SECONDS)
        .callTimeout(seconds + 30, TimeUnit.SECONDS).build()

    @Synchronized override fun toString() = "$calls requests, $" + "%.4f".format(Locale.ROOT, micros / 1e6) +
        ", without a receipt that makes sense ${calls - read}, models $models"

    private companion object { const val MOST_BYTES = 8_000_000L }
}

/** The table and the verdict of the plan, from the rows alone. */
internal object CausalReport {
    private const val SURE = 0.05
    private const val READS_WELL = 0.95
    /** Written before the run: below this no claim is made, whatever the numbers say. */
    const val PLANNED = 300
    const val ENOUGH = 285
    const val ENOUGH_OF_A_TYPE = 27

    fun of(rows: List<JSONObject>): String {
        val whole = rows.filter { it.getString("state") == "completed" }
        val types = rows.groupBy { it.getString("type") }.toSortedMap()
        val better = whole.count { right(it, "engine") && !right(it, "deep") }
        val worse = whole.count { !right(it, "engine") && right(it, "deep") }
        val lost = rows.filter { it !in whole }
        // A lost question may have gone either way. Only a first deep answer that did arrive rules one way out.
        val couldBeWorse = lost.count { it.getString("baseline") != "completed" || right(it, "deep") }
        val couldBeBetter = lost.count { it.getString("baseline") != "completed" || !right(it, "deep") }
        val calculated = rows.filter { it.get("calculated") is String }
        val unread = lost.count { it !in calculated }
        val good = calculated.count { right(it, "calculated") }
        val quiet = whole.filter { it.getString("verdict") == "AGREED" && !it.getBoolean("disagreement") }
        val split = whole.filter { it.getBoolean("disagreement") }
        val base = rows.filter { it.getString("baseline") == "completed" }
        val shallow = whole.count { r ->
            r.getJSONArray("levels").let { l -> (0 until l.length()).any { l.get(it) != "deep" } }
        }
        val enough = enough(rows)
        val reads = if (!enough) "INCOMPLETE, NO CLAIM" else if (reads(good, calculated.size + unread)) "READS WELL"
            else "NOT PROVEN TO READ WELL"
        return (listOf("planned ${rows.size}, compared ${whole.size}, failed ${rows.size - whole.size}, " +
            "fell back to the fast model $shallow",
            "deep thinking alone, also where only a later call failed: right ${base.count { right(it, "deep") }} " +
                "of ${base.size}",
            line("all", whole)) + types.map { (name, all) ->
                line(name, all.filter { it in whole }) + ", failed ${all.count { it !in whole }}"
            } + listOf(
            "engine against deep on the ${whole.size} compared questions only: better $better, worse $worse, p %.4f"
                .format(Locale.ROOT, twoSided(minOf(better, worse), better + worse)),
            "all $PLANNED, lost questions counted against each claim (up to $couldBeWorse worse, $couldBeBetter " +
                "better): " +
                if (enough) verdict(better, worse, couldBeWorse, couldBeBetter) else "INCOMPLETE, NO CLAIM",
            "calculator gave an answer to ${calculated.size}, right $good, not known because of a lost call $unread " +
                "(counted as wrong): $reads",
            "agreed at once ${quiet.size}, right ${quiet.count { right(it, "engine") }}; disagreed ${split.size}, " +
                "right ${split.count { right(it, "engine") }}")).joinToString("\n")
    }

    fun enough(rows: List<JSONObject>): Boolean {
        val whole = rows.filter { it.getString("state") == "completed" }
        val types = rows.map { it.getString("type") }.toSet()
        return rows.size == PLANNED && whole.size >= ENOUGH &&
            types.all { t -> whole.count { it.getString("type") == t } >= ENOUGH_OF_A_TYPE }
    }

    private fun reads(good: Int, all: Int) = all > 0 && good >= READS_WELL * all

    private fun right(row: JSONObject, method: String) = row.get(method) == row.getString("truth")

    private fun line(name: String, rows: List<JSONObject>) =
        "%-18s %3d questions | deep right %3d | engine right %3d | ".format(Locale.ROOT, name, rows.size,
            rows.count { right(it, "deep") }, rows.count { right(it, "engine") }) +
        "calculator right ${rows.count { right(it, "calculated") }}, " +
        "wrong ${rows.count { it.get("calculated") is String && !right(it, "calculated") }}, " +
        "no answer ${rows.count { it.get("calculated") !is String }}"

    /** A claim must still hold when every lost question went the other way. */
    fun verdict(better: Int, worse: Int, couldBeWorse: Int, couldBeBetter: Int): String = when {
        sure(better, worse + couldBeWorse) -> "GAIN PROVEN"
        sure(worse, better + couldBeBetter) -> "HARM"
        else -> "GAIN NOT PROVEN"
    }

    private fun sure(many: Int, few: Int) = many > few && twoSided(few, many + few) < SURE

    fun twoSided(few: Int, n: Int): Double {
        var term = Math.pow(0.5, n.toDouble())
        var sum = term
        for (k in 1..few) { term *= (n - k + 1).toDouble() / k; sum += term }
        return minOf(1.0, 2 * sum)
    }
}
