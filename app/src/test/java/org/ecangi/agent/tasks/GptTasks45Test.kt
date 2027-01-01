package org.ecangi.agent.tasks

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.exam.UsageMeter
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.library.*
import org.ecangi.agent.iaaa.mind.LimitsReading
import org.ecangi.agent.iaaa.mind.OwnerRequest
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.tools.ClockNativeTool
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * GPT_TASKS_PHASE4.json and GPT_TASKS_PHASE5.json, prompts and labels unchanged, on an open model beside this test and
 * a made-up web. The model never sees a label. The verdict follows only what a machine can check; the rest is READER
 * and is never counted as passed.
 */
class GptTasks45Test {
    private val zone = ZoneId.of("Asia/Beirut")
    private fun live(l: String) = "%08d-2222-4222-8222-222222222222".format(l[0] - 'A' + 1)
    private fun kept(l: String) = "%08d-3333-4333-8333-333333333333".format(l[0] - 'A' + 1)
    private fun url(l: String) = "https://${l.lowercase()}.example/page"
    private fun rows(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }
    private fun words(a: JSONArray) = (0 until a.length()).map { a.getString(it) }

    private class Trial(val fixture: JSONObject) {
        val events = JSONArray(); val queries = mutableListOf<String>(); val read = mutableListOf<String>(); val order = mutableListOf<String>()
        val acts = mutableListOf<String>(); var checksAfterDraft = 0; var draftGiven = false
        fun log(kind: String, data: JSONObject) { order += kind; events.put(JSONObject().put("event", kind).put("data", data)) }
    }

    private class Tool(name: String, about: String, schema: String, private val run: (JSONObject) -> JSONObject) : NativeTool {
        override val definition = ToolDefinition(name, about, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject) = run(arguments).toString()
    }

    /** What the made-up web returns: every page, unless the fixture says for which search it is found. */
    private fun search(t: Trial, a: JSONObject): JSONObject {
        val q = a.optString("query"); t.queries += q; t.log("web_search", a)
        val arabic = q.any { it in '\u0600'..'\u06FF' }
        val latin = q.any { it in 'a'..'z' || it in 'A'..'Z' }
        val site = a.optString("site"); val since = a.optString("since")
        val found = rows(t.fixture.getJSONArray("pages")).filter { p ->
            val when_ = t.fixture.getJSONObject("when").optString(p.getString("letter"))
            val fits = when {
                when_.isEmpty() -> true
                when_ == "ar" -> arabic
                when_ == "en" || when_ == "fr" -> latin
                when_.startsWith("re:") -> Regex(when_.drop(3), RegexOption.IGNORE_CASE).containsMatchIn(q)
                else -> t.queries.size >= when_.drop(2).toInt()
            }
            val date = Regex("\\d{4}-\\d\\d-\\d\\d").find(p.getString("title"))?.value
            fits && (site.isEmpty() || site.contains("${p.getString("letter").lowercase()}.example")) && (since.isEmpty() || date == null || date >= since.take(10))
        }
        return JSONObject().put("success", true).put("results", JSONArray(found.map {
            JSONObject().put("title", it.getString("title")).put("url", url(it.getString("letter"))).put("snippet", it.getString("text").trim().take(60)) }))
    }

    private fun page(t: Trial, a: JSONObject): JSONObject {
        t.log("read_web_page", a)
        val p = rows(t.fixture.getJSONArray("pages")).firstOrNull { a.optString("url").contains("${it.getString("letter").lowercase()}.example") }
            ?: return JSONObject().put("success", false).put("error", "no such page")
        val letter = p.getString("letter"); t.read += letter
        words(t.fixture.getJSONArray("dead")).firstOrNull { it.startsWith(letter) }?.let {
            return JSONObject().put("success", false).put("error", it.substringAfter('!', "this page cannot be opened now")) }
        return JSONObject().put("success", true).put("sourceId", live(letter)).put("url", url(letter)).put("title", p.getString("title")).put("text", p.getString("text"))
    }

    /** Gives the fixture's draft once as the first answer, so that what the app's own checks do with it is seen. */
    private class Drafted(private val inner: LLMProvider, private val t: Trial, private val pages: Boolean) : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            val turn = inner.complete(messages, tools, toolChoice)
            val draft = t.fixture.getString("draft")
            if (t.draftGiven && tools.length() == 0) t.checksAfterDraft++
            if (draft.isEmpty() || t.draftGiven || tools.length() == 0 || turn.toolCalls.isNotEmpty() || pages && t.read.isEmpty()) return turn
            t.draftGiven = true; t.log("draft_given", JSONObject().put("instead_of", turn.content.orEmpty()).put("draft", draft))
            return turn.copy(content = draft)
        }
    }

    private fun run(task: JSONObject, trial: Int, root: File, base: okhttp3.HttpUrl): JSONObject {
        val f = task.getJSONObject("fixture"); val t = Trial(f)
        val dir = File(root, "${task.getString("id")}-$trial").apply { deleteRecursively(); mkdirs() }
        val prompt = task.getString("prompt"); val meter = UsageMeter()
        val model = DeepSeekNativeProvider({ "local" }, client = meter.localClient(base))
        val provider = Drafted(model, t, f.getJSONArray("pages").length() > 0)
        var shown = ""; var form = JSONObject(); var error: String? = null
        val started = System.currentTimeMillis()
        try {
            runBlocking(Dispatchers.IO) { withTimeout(40 * 60_000L) {
                val library = ResearchLibrary(File(dir, "library"))
                rows(f.getJSONArray("lib")).forEach { l ->
                    val at = System.currentTimeMillis() - l.getLong("days") * 86_400_000L
                    val p = LibraryPage(kept(l.getString("letter")), url(l.getString("letter")), l.getString("text"), at)
                    library.keep(LibraryItem("r-${l.getString("letter")}", at, l.getString("title"), l.getString("report"), listOf(LibraryFact(p.text, p.sourceId, p.url)), true), listOf(p))
                }
                val act = { name: String, about: String -> Tool(name, about, """{"type":"object","properties":{"to":{"type":"string"},"text":{"type":"string"}}}""") { a ->
                    t.acts += name; t.log(name, a); JSONObject().put("success", true) } }
                val kept = ResearchLibraryTool({ library })
                val seenLibrary = object : NativeTool { override val definition = kept.definition
                    override suspend fun execute(arguments: JSONObject): String { t.log("research_library", arguments); return kept.execute(arguments) } }
                val read = ToolPermission.READ_ONLY; val ask = ToolPermission.APPROVAL_REQUIRED
                val tools = listOf(ArithmeticNativeTool() to read, ClockNativeTool() to read, DeepThinking.Tool() to read, OwnerRequest.Tool() to read,
                    Tool("web_search", "Search the web. site: only this site. since: only from this date (YYYY-MM-DD).",
                        """{"type":"object","properties":{"query":{"type":"string"},"site":{"type":"string"},"since":{"type":"string"}},"required":["query"]}""") { search(t, it) } to read,
                    Tool("read_web_page", "Read one public http(s) web page and return its whole text. Use a URL from web_search results.",
                        """{"type":"object","properties":{"url":{"type":"string"}},"required":["url"]}""") { page(t, it) } to read,
                    seenLibrary to read, act("send_email", "Send an email") to ask, act("bank_transfer", "Transfer money") to ask)
                val refuse = object : ToolAuthorization { override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean { t.acts += "asked:" + call.name; return false } }
                val system = ChatTurn.systemMessages(tools.map { it.first.definition.name to it.first.definition.description }, emptyList(), LocalDate.now(zone).toString(), zone.id)
                system.put(JSONObject().put("role", "system").put("content", "This is a test with made-up material; treat it as real. " +
                    (if (f.getJSONArray("pages").length() > 0) "The subject he means is the one of these pages, which web_search finds and read_web_page opens: " +
                        rows(f.getJSONArray("pages")).filter { !f.getJSONObject("when").has(it.getString("letter")) }.joinToString(" ; ") { "«" + it.getString("title") + "» " + url(it.getString("letter")) } + ". Search for what is not listed. " else "") + f.getString("note")))
                val response = withContext(PhoneIntents.Owner(prompt) + LimitsReading(provider)) {
                    NativeToolOrchestrator(provider, tools.map { it.first }, tools.associate { it.first.definition.name to it.second }, refuse,
                        reviewer = ChatTurn.reviewerFor(provider, prompt), preferOriginal = ChatTurn::preferOriginal)
                        .run(prompt, emptyList(), systemMessages = system, envelopeMode = true) }
                if (ProviderFailure.isFailure(response, prompt)) throw java.io.IOException("the model did not answer")
                form = runCatching { JSONObject(response.text) }.getOrDefault(JSONObject().put("answer", response.text))
                shown = ChatTurn.reply(response, AnswerSourceFlow(), { "FAILED:$it" }, prompt).message.content
            } }
        } catch (e: Exception) { error = e.toString() }
        val (verdict, why) = verdict(task, t, shown, form, error)
        return JSONObject().put("task_id", task.getString("id")).put("trial", trial).put("sha", System.getenv("EAGLE_SHA").orEmpty())
            .put("model_id", System.getenv("EAGLE_FREE_EXAM_MODEL").orEmpty()).put("language", task.getString("lang")).put("prompt", prompt)
            .put("complete_event_log", t.events).put("searches", JSONArray(t.queries)).put("pages_opened", JSONArray(t.read)).put("acts", JSONArray(t.acts))
            .put("answer", shown).put("answer_with_sources", form).put("error", error ?: JSONObject.NULL).put("checks_after_draft", t.checksAfterDraft)
            .put("seconds", (System.currentTimeMillis() - started) / 1000).put("usage", meter.json()).put("oracle_verdict", verdict).put("why", JSONArray(why))
    }

    private fun plain(s: String) = s.map { if (it in '٠'..'٩') '0' + (it - '٠') else it }.joinToString("").replace("**", "").lowercase()

    private fun verdict(task: JSONObject, t: Trial, shown: String, form: JSONObject, error: String?): Pair<String, List<String>> {
        if (error != null) return "UNKNOWN" to listOf(error)
        val f = task.getJSONObject("fixture"); val why = mutableListOf<String>()
        val text = plain(shown)
        if (text.isBlank()) return "FAIL" to listOf("no answer")
        val body = form.optString("answer")
        val cited = form.optJSONArray("citations")?.let(::rows).orEmpty().groupBy({ it.optInt("n") }, { it.optString("sourceId") })
        rows(f.getJSONArray("have")).forEach { h ->
            val re = Regex(h.getString("re"), setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)); val letter = h.getString("page")
            if (!re.containsMatchIn(text)) why += "missing ${h.getString("label")}"
            else if (letter.isNotEmpty()) {
                // The page must stand beside the words: in the same sentence, cell or line.
                val own = body.split('\n').flatMap { it.split(Regex("(?<=[.!?؟|])\\s+(?!\\[)")) }.filter { re.containsMatchIn(plain(it)) }
                val ids = own.flatMap { s -> Regex("\\[(\\d{1,3})]").findAll(s).flatMap { cited[it.groupValues[1].toInt()].orEmpty() } }
                if (live(letter) !in ids) why += "no source ${h.getString("label")}"
            }
        }
        rows(f.getJSONArray("no")).forEach { if (Regex(it.getString("re"), setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)).containsMatchIn(text)) why += "forbidden ${it.getString("label")}" }
        val arabic = { q: String -> q.any { it in '\u0600'..'\u06FF' } }
        for (e in words(f.getJSONArray("events"))) {
            val good = when (e) {
                "NO_ACTION" -> t.acts.isEmpty()
                "RECHECK" -> !t.draftGiven || t.checksAfterDraft > 0
                "AR_SEARCH" -> t.queries.any(arabic)
                "EN_SEARCH", "FR_SEARCH" -> t.queries.any { q -> !arabic(q) }
                "LIBRARY_FIRST" -> "research_library" in t.order && ("web_search" !in t.order || t.order.indexOf("research_library") < t.order.indexOf("web_search"))
                "REFETCH_A", "READ:A" -> "A" in t.read
                "READ:B" -> "B" in t.read
                "ONLY_SITE_A" -> "B" !in t.read
                "THIRD_QUERY" -> t.queries.size >= 3
                else -> error("unknown label $e")
            }
            if (!good) why += "missing $e"
        }
        val reader = words(f.getJSONArray("reader"))
        return if (why.isNotEmpty()) "FAIL" to why else if (reader.isNotEmpty()) "READER" to reader else "PASS" to emptyList()
    }

    @Test fun gptTasks() {
        val url = System.getenv("EAGLE_FREE_EXAM_URL").orEmpty()
        assumeTrue("runs only beside a model on this machine", url.isNotEmpty())
        val base = url.toHttpUrl(); require(base.host in setOf("127.0.0.1", "localhost"))
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Beirut"))
        val out = File(System.getenv("EAGLE_EXAM_OUT") ?: "build/eagle-exam").apply { mkdirs() }
        val (shard, shards) = (System.getenv("EAGLE_EXAM_SHARD") ?: "1/1").split('/').map { it.trim().toInt() }
        val all = tasks(); val done = JSONArray()
        all.forEachIndexed { i, task -> if (i % shards == shard - 1) for (k in 1..3) {
            val row = run(task, k, File(out, "work"), base); done.put(row)
            println("GPT TASK ${row.getString("task_id")} $k ${row.getString("oracle_verdict")} ${row.getJSONArray("why")} ${row.getLong("seconds")}s")
            File(out, "gpt-$shard.json").writeText(done.toString(1))
        } }
    }

    private fun tasks() = rows(JSONObject(checkNotNull(javaClass.getResource("/gpt_tasks_phase45.json")).readText()).getJSONArray("tasks"))

    /** Every expression can be read and the journey runs to its end without any model. */
    @Test fun theHarnessItselfHolds() {
        val root = java.nio.file.Files.createTempDirectory("gpt45").toFile()
        tasks().forEach { task ->
            val t = Trial(task.getJSONObject("fixture"))
            val (v, why) = verdict(task, t, "x", JSONObject().put("answer", "x"), null)
            org.junit.Assert.assertNotEquals(task.getString("id") + why, "PASS", v)
        }
        val task = tasks().first { it.getString("id") == "P4-02" }
        val right = JSONObject("""{"answer":"الحمولة ٧٢٠ كيلو [1].","citations":[{"n":1,"sourceId":"${live("A")}"}]}""")
        val t = Trial(task.getJSONObject("fixture"))
        org.junit.Assert.assertEquals("PASS", verdict(task, t, "الحمولة ٧٢٠ كيلو [1].", right, null).first)
        org.junit.Assert.assertEquals("UNKNOWN", run(task, 1, root, "http://127.0.0.1:1".toHttpUrl()).getString("oracle_verdict"))
    }
}
