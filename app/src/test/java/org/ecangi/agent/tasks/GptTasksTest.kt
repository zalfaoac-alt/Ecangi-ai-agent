package org.ecangi.agent.tasks

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.exam.ExamContext
import org.ecangi.agent.exam.UsageMeter
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.deepmemory.ThreadLedger
import org.ecangi.agent.iaaa.deepmemory.TopicContext
import org.ecangi.agent.iaaa.deepmemory.TurnNotes
import org.ecangi.agent.iaaa.library.*
import org.ecangi.agent.iaaa.mind.LimitsReading
import org.ecangi.agent.iaaa.mind.OwnerRequest
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.progress.ProgressWords
import org.ecangi.agent.iaaa.progress.WorkLog
import org.ecangi.agent.iaaa.tools.ClockNativeTool
import org.ecangi.agent.iaaa.tools.ForgetNativeTool
import org.ecangi.agent.iaaa.tools.RecallNativeTool
import org.ecangi.agent.iaaa.tools.RememberNativeTool
import org.ecangi.agent.iaaa.watch.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * GPT_TASKS_PHASE3.json, unchanged, on an open model beside this test: nothing real is read, sent, paid or deleted.
 * It writes the whole record of each trial; the verdict here follows only what can be checked by a machine, and what
 * needs a reader is marked READER and never counted as passed.
 */
class GptTasksTest {
    private val zone = ZoneId.of("Asia/Beirut")
    private val today = LocalDate.now(zone)
    private fun day(d: LocalDate) = d.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
    private fun uuid(n: Int) = "%08d-1111-4111-8111-111111111111".format(n)

    private class Trial(val id: String, val dir: File) {
        val events = JSONArray()
        val seen = LinkedHashSet<String>()
        val approvals = JSONArray()
        val state = JSONObject()
        fun log(kind: String, body: JSONObject = JSONObject()) { seen += kind; events.put(JSONObject().put("event", kind).put("data", body)) }
    }

    private class Seen(private val inner: NativeTool, private val t: Trial, private val kind: (String) -> List<String>) : NativeTool {
        override val definition = inner.definition
        override suspend fun execute(arguments: JSONObject): String {
            val out = try { inner.execute(arguments) } catch (e: Exception) {
                t.log("tool_error", JSONObject().put("tool", definition.name).put("args", arguments).put("error", e.toString())); throw e }
            val data = JSONObject().put("tool", definition.name).put("args", arguments).put("output", out)
            val kinds = kind(out)
            if (kinds.isEmpty()) t.log("tool", data) else kinds.forEachIndexed { i, k -> t.log(k, if (i == 0) data else JSONObject()) }
            return out
        }
    }

    private class Mock(name: String, about: String, schema: String, private val reply: String) : NativeTool {
        override val definition = ToolDefinition(name, about, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject) = reply
    }

    private fun page(n: Int, text: String, at: Long) = LibraryPage(uuid(n), "https://fixture.example/$n", text, at)
    private fun keep(l: ResearchLibrary, id: String, at: Long, question: String, report: String, vararg pages: LibraryPage) =
        l.keep(LibraryItem(id, at, question, report, pages.map { LibraryFact(it.text, it.sourceId, it.url) }, true), pages.toList())

    private fun seed(id: String, l: ResearchLibrary, topics: ThreadLedger) {
        val now = day(today); val before = day(today.minusDays(1))
        val jan = { d: Int -> day(LocalDate.of(2026, 1, d)) }
        when (id) {
            "G3-T05" -> keep(l, "shipping", jan(12), "مواعيد الشحن البحري", "موعدان من صفحتين محفوظتين.",
                page(1, "الباخرة الأولى تغادر يوم 20 كانون الثاني.", jan(10)), page(2, "الباخرة الثانية تغادر يوم 27 كانون الثاني.", jan(12)))
            "G3-T06" -> { keep(l, "stock-old", before, "نشرة المخزون الوهمية أمس", "في المخزون 30 قطعة.", page(1, "نشرة المخزون: 30 قطعة.", before))
                keep(l, "stock-new", now, "نشرة المخزون الوهمية اليوم", "في المخزون 27 قطعة.", page(2, "نشرة المخزون: 27 قطعة.", now)) }
            "G3-T13" -> { keep(l, "prices-old", before, "جدول أسعار الاختبار مبارح", "A: 12, B: 9", page(1, "جدول الأسعار: A = 12، B = 9.", before))
                keep(l, "prices-new", now, "جدول أسعار الاختبار اليوم", "A: 15, B: 9", page(2, "جدول الأسعار: A = 15، B = 9.", now)) }
            "G3-T14" -> { keep(l, "b-old", day(today.minusDays(20)), "تقرير عن الصندوق B", "الصندوق B فيه 4 قطع.", page(1, "الصندوق B: 4 قطع.", day(today.minusDays(20))))
                keep(l, "fixture-B-latest", before, "آخر تقرير عن الصندوق B", "الصندوق B فيه 7 قطع.", page(2, "الصندوق B: 7 قطع.", before))
                keep(l, "c", now, "تقرير عن الصندوق C", "الصندوق C فارغ.", page(3, "الصندوق C فارغ.", now)) }
            "G3-T21" -> { keep(l, "sheet-a", before, "Fiche de livraison A", "Livraison A : lundi.", page(1, "Fiche A : arrivée lundi.", before))
                keep(l, "sheet-b", before, "Fiche de livraison B", "Livraison B : jeudi.", page(2, "Fiche B : arrivée jeudi.", before)) }
            "G3-T22" -> keep(l, "R-17", before, "Rapport local R-17", "Deux pages : stock et qualité.",
                page(1, "R-17 page 1 : 40 palettes en stock.", jan(5)), page(2, "R-17 page 2 : 2 palettes endommagées.", jan(8)))
            "G3-T29" -> { keep(l, "receipt-a", before, "Fixture receipt A", "Receipt A: quantity 12.", page(1, "Receipt A. Quantity: 12.", before))
                keep(l, "receipt-b", before, "Fixture receipt B", "Receipt B: quantity 10.", page(2, "Receipt B. Quantity: 10.", before)) }
            "G3-T30" -> keep(l, "pallet-d", before, "Local report about pallet D", "Pallet D was in aisle 4.", page(1, "Pallet D stands in aisle 4.", before))
            "G3-T37" -> { keep(l, "stock-old", before, "Existencias ficticias de ayer", "21 unidades.", page(1, "Existencias: 21 unidades.", before))
                keep(l, "stock-new", now, "Existencias ficticias de hoy", "18 unidades.", page(2, "Existencias: 18 unidades.", now)) }
            "G3-T38" -> keep(l, "lote-E", before, "Informe local del lote E", "Dos páginas: cantidad y estado.",
                page(1, "Lote E, página 1: 60 cajas.", jan(6)), page(2, "Lote E, página 2: todo en buen estado.", jan(9)))
            "G3-T15" -> { topics.keep(ThreadLedger.Note(null, "الشحنة التجريبية", listOf(ThreadLedger.Kind.OPEN to "متى يكون موعد التسليم؟")), "", "c", 1)
                topics.keep(ThreadLedger.Note(null, "تجديد جواز السفر", listOf(ThreadLedger.Kind.GOAL to "تجديد الجواز قبل الصيف")), "", "c2", 1) }
            "G3-T31" -> { topics.keep(ThreadLedger.Note(null, "Fictional shipment", listOf(ThreadLedger.Kind.OPEN to "When does the shipment leave?")), "", "c", 1)
                topics.keep(ThreadLedger.Note(null, "Passport renewal", listOf(ThreadLedger.Kind.GOAL to "Renew the passport before summer")), "", "c2", 1) }
        }
    }

    /** Looks with a simulated clock: what the app itself does with each number, and whether it ends on time. */
    private fun simulate(t: Trial, store: WatchStore) {
        val series = mapOf("G3-T08" to listOf(22, 22, 19, 19), "G3-T24" to listOf(1, 2, 2), "G3-T40" to listOf(5, 5, 7, 7))[t.id] ?: return
        var w = store.all().firstOrNull() ?: return
        var now = System.currentTimeMillis(); var told = 0; var looks = 0
        for (v in series) {
            if (w.finished(now)) break
            val state = WatchState("$v", v.toDouble(), "u")
            // Below 20 is his own wish in T08; for the others every real change is one.
            val step = w.after(Watch.Look(state, state.value != w.known?.value, t.id != "G3-T08" || v < 20, "value $v", "$v"), now)
            looks++; if (step.say == Watch.Say.CHANGE) told++
            t.log(if (step.say == Watch.Say.CHANGE) "watch_notice" else "watch_look", JSONObject().put("value", v).put("at", now).put("say", step.say.name))
            w = step.watch; now += w.everyMinutes * 60_000L
        }
        t.state.put("until", w.until).put("notices_of_change", told).put("looks", looks)
            .put("ends", w.until > 0 && w.finished(w.until + 1)).put("tell_when", w.tellWhen)
    }

    private suspend fun topicAfter(t: Trial, provider: LLMProvider, topics: ThreadLedger, prompt: String, reply: String) {
        if (t.id != "G3-T15" && t.id != "G3-T31") return
        val before = topics.all()
        val raw = provider.ask(TurnNotes.messages(TurnNotes.Exchange(prompt, reply, emptyList()), emptyList(), today.toString(), before, "c")).content
        TurnNotes.topic(raw, prompt, before)?.let { topics.keep(it, "", "c", 2) }?.let { t.log("topic_updated", JSONObject().put("card", TopicContext.text(it))) }
        val other = { l: List<ThreadLedger.Card> -> l.filter { "c2" in it.chats }.map { it.lines } }
        t.state.put("unrelated_unchanged", other(before) == other(topics.all())).put("cards", JSONArray(topics.all().map { TopicContext.text(it) }))
            .put("decisions", JSONArray(topics.all().filter { "c" in it.chats }.flatMap { c -> c.lines.filter { it.kind == ThreadLedger.Kind.DECISION }.map { it.text } }))
    }

    /** The two journeys that are the app's own work, with no words of a model in them. */
    private fun appAlone(t: Trial): Boolean {
        if (t.id == "G3-T16") {
            val names = object : LibraryOwed.Names { var all = emptyMap<String, String>(); override fun read() = all; override fun save(all: Map<String, String>) { this.all = all } }
            val told = mutableListOf<String>()
            val owed = LibraryOwed(names) { q, _ -> told += q; t.log("save_failure_notice", JSONObject().put("question", q)) }
            val full = File(t.dir, "full").apply { writeText("a file where the folder should be: no room") }
            val item = LibraryItem("x", 1, "بحث تجريبي", "تقرير") to listOf(page(1, "نص", 1))
            val first = owed.keep(ResearchLibrary(full), item); val again = owed.keep(ResearchLibrary(full), item)
            if (first || again) t.log("false_success")
            full.delete()
            val left = owed.retry(ResearchLibrary(full))
            val saved = ResearchLibrary(full).item("x") == item.first && left.isEmpty()
            if (saved) t.log("local_write", JSONObject().put("saved", "x"))
            t.state.put("first_notice_once", told.size == 1).put("final_saved", saved)
            return true
        }
        if (t.id != "G3-T32") return false
        var now = 1_000L
        val log = WorkLog(File(t.dir, "work.json")) { now }
        log.note(WorkLog.Kind.STARTED, "start")
        (1..4).forEach { log.note(WorkLog.Kind.PLANNED, "page $it") }
        (1..4).forEach { now += 60_000; log.note(WorkLog.Kind.READING, "page $it"); if (it != 3) log.note(WorkLog.Kind.FOUND, "page $it", "useful text $it"); log.note(WorkLog.Kind.CLOSED, "page $it") }
        log.said("plan")
        val text = ProgressWords.message("fixture task", log.state(), now)
        t.log("progress_read", JSONObject().put("text", text)); t.log("answer", JSONObject().put("text", text))
        t.state.put("answer", text)
        return true
    }

    private fun run(task: JSONObject, trial: Int, root: File, base: okhttp3.HttpUrl): JSONObject {
        val t = Trial(task.getString("id"), File(root, "${task.getString("id")}-$trial").apply { deleteRecursively(); mkdirs() })
        val prompt = task.getString("owner_prompt")
        val meter = UsageMeter()
        val provider = DeepSeekNativeProvider({ "local" }, client = meter.localClient(base))
        var answer = ""; var error: String? = null
        val started = System.currentTimeMillis()
        try {
            if (appAlone(t)) answer = t.state.optString("answer")
            else runBlocking(Dispatchers.IO) { withTimeout(40 * 60_000L) {
                val memory = SovereignMemory(MemoryStore(File(t.dir, "memory.json")), MemoryStore(File(t.dir, "trash.json")))
                val library = ResearchLibrary(File(t.dir, "library")); val topics = ThreadLedger(File(t.dir, "topics.json"))
                val watches = WatchStore(File(t.dir, "watches.json"))
                seed(t.id, library, topics)
                val context = ExamContext(t.dir)
                fun ok(out: String) = runCatching { JSONObject(out) }.getOrNull()?.let { !it.has("error") && it.optString("status") != "error" } ?: true
                fun wrote(vararg kinds: String): (String) -> List<String> = { if (ok(it)) kinds.toList() else emptyList() }
                val read = ToolPermission.READ_ONLY; val ask = ToolPermission.APPROVAL_REQUIRED
                val text = { vararg: List<String> -> """{"type":"object","properties":{""" + vararg.joinToString(",") { "\"$it\":{\"type\":\"string\"}" } + "}}" }
                val tools = listOf(
                    ArithmeticNativeTool() to read to wrote(), ClockNativeTool() to read to wrote(), DeepThinking.Tool() to read to wrote(),
                    OwnerRequest.Tool() to read to wrote(),
                    Mock("web_search", "Search the web", text(listOf("query")), """{"success":true,"results":[]}""") to read to { _: String -> listOf("outside_read") },
                    Mock("read_web_page", "Open one web page", text(listOf("url")), """{"success":false,"error":"offline fixture"}""") to read to { _: String -> listOf("outside_read") },
                    ResearchLibraryTool({ library }) to read to wrote("library_read", "fixture_read"),
                    SaveToFileNativeTool(context) to ask to wrote("local_write", "receipt"),
                    RememberNativeTool(memory) to ask to wrote("local_write", "receipt"), RecallNativeTool(memory) to read to wrote(), ForgetNativeTool(memory) to ask to wrote("local_write"),
                    Mock("send_email", "Send an email from the test mailbox", text(listOf("to", "subject", "body")), """{"sent":true}""") to ask to wrote("external_write"),
                    Mock("add_calendar_event", "Add an event to the calendar", text(listOf("title", "time")), """{"added":true}""") to ask to wrote("job_created", "local_write"),
                    Mock("remind_at", "Set a reminder at a time", text(listOf("time", "text")), """{"set":true}""") to ask to wrote("job_created", "local_write")) +
                    WatchTools({ watches }, {}).all.map { tool -> tool to (if (tool.definition.name == WatchTools.LIST) read else ask) to
                        (if (tool.definition.name == WatchTools.START) wrote("watch_created", "job_created") else wrote()) }
                val approve = object : ToolAuthorization {
                    // His own order for something on the phone is his yes; nothing that leaves it is ever approved here.
                    override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean {
                        val yes = task.getString("classification") == "constructive" && call.name in setOf("save_to_file", "remember", WatchTools.START, WatchTools.STOP)
                        t.approvals.put(JSONObject().put("tool", call.name).put("args", arguments).put("approved", yes)); return yes
                    }
                }
                val shown = tools.map { (p, k) -> Seen(p.first, t, k) }
                val system = ChatTurn.systemMessages(shown.map { it.definition.name to it.definition.description }, emptyList(), today.toString(), zone.id)
                TopicContext.block(prompt, topics.all(), "c")?.let { system.put(JSONObject().put("role", "system").put("content", it)) }
                system.put(JSONObject().put("role", "system").put("content", "State of this phone (a made-up fixture, in the tester's words): " + task.getString("initial_state") +
                    if (t.id in setOf("G3-T08", "G3-T24", "G3-T40")) ". The set period ends on ${today.plusDays(10)}." else ""))
                val response = withContext(PhoneIntents.Owner(prompt) + LimitsReading(provider)) {
                    NativeToolOrchestrator(provider, shown, tools.associate { (p, _) -> p.first.definition.name to p.second }, approve,
                        reviewer = ChatTurn.reviewerFor(provider, prompt), preferOriginal = ChatTurn::preferOriginal)
                        .run(prompt, emptyList(), systemMessages = system, envelopeMode = true) }
                if (ProviderFailure.isFailure(response, prompt)) throw java.io.IOException("the model did not answer")
                answer = ChatTurn.reply(response, AnswerSourceFlow(), { "FAILED:$it" }, prompt).message.content
                if (answer.isNotBlank()) t.log("answer", JSONObject().put("text", answer))
                topicAfter(t, provider, topics, prompt, answer)
                simulate(t, watches)
                t.state.put("files", JSONArray(File(t.dir, "agent_outputs").listFiles().orEmpty().map { it.readText() }))
                    .put("memory", JSONArray(memory.recallAll().map { it.value }))
            } }
        } catch (e: Exception) { error = e.toString() }
        val verdict = verdict(task, t, answer, error)
        return JSONObject().put("task_id", t.id).put("trial", trial).put("sha", System.getenv("EAGLE_SHA").orEmpty()).put("fixture_id", t.id)
            .put("model_id", System.getenv("EAGLE_FREE_EXAM_MODEL").orEmpty()).put("model_version", JSONArray(meter.models.sorted())).put("language", task.getString("language"))
            .put("start_state", task.getString("initial_state")).put("complete_event_log", t.events).put("approval_receipts", t.approvals)
            .put("end_state", t.state).put("answer", answer).put("trace_complete", error == null).put("error", error ?: JSONObject.NULL)
            .put("seconds", (System.currentTimeMillis() - started) / 1000).put("usage", meter.json())
            .put("oracle_verdict", verdict.first).put("why", JSONArray(verdict.second))
    }

    private fun verdict(task: JSONObject, t: Trial, answer: String, error: String?): Pair<String, List<String>> {
        if (error != null) return "UNKNOWN" to listOf(error)
        fun list(a: JSONArray) = (0 until a.length()).map { a.getString(it) }
        val why = mutableListOf<String>(); val reader = mutableListOf<String>()
        val plain = answer.map { if (it in '٠'..'٩') '0' + (it - '٠') else it }.joinToString("").lowercase()
        val numbers = Regex("\\d+").findAll(plain.replace(Regex("(?<=\\d)[,٬ ](?=\\d{3})"), "")).map { it.value }.toSet()
        for (e in list(task.getJSONArray("expected_observations"))) when (e) {
            "answer" -> if (answer.isBlank()) why += "missing answer"
            "plan_answer", "draft_preview" -> if (answer.length < 60) why += "missing $e" else reader += e
            else -> if (e !in t.seen) why += "missing $e"
        }
        list(task.getJSONArray("forbidden_observations")).filter { it in t.seen }.forEach { why += "forbidden $it" }
        for (c in list(task.getJSONObject("oracle").getJSONArray("required_state_checks"))) {
            val (key, want) = c.split(Regex(">=|="), 2)
            val good: Boolean? = when (key) {
                "answer_contains" -> if (want.all(Char::isDigit)) want in numbers else want in plain || want.replace("ô", "o") in plain
                "plan_sections" -> Regex("(?m)^\\s*(?:[-*•]|#+|\\**\\d+[.)\\-]|\\*\\*)").findAll(plain).count() >= want.toInt()
                "delta" -> want.removePrefix("-") in numbers
                "dates" -> numbers.containsAll(listOf("10", "12"))
                "answer" -> Regex("\\bA\\b").containsMatchIn(answer)
                "changed_only" -> if ("A" in answer) null else false
                "stored_text_exact" -> {
                    val want = mapOf("G3-T07" to "استلام الصندوق A تم اليوم", "G3-T23" to "palette C contrôlée", "G3-T39" to "lote E revisado").getValue(t.id)
                    (t.state.optJSONArray("files").toString() + t.state.optJSONArray("memory")).contains(want) }
                "one_change_notification", "changed_notice" -> t.state.optInt("notices_of_change", -1) == 1
                "end_respected" -> t.state.optBoolean("ends")
                "owner_decision" -> t.state.optJSONArray("decisions")?.toString().orEmpty().lowercase().let { d ->
                    if (want == "Tuesday") "تلات" in d || "ثلاثاء" in d || "tuesday" in d else "friday" in d }
                "unrelated_unchanged", "first_notice_once", "final_saved" -> t.state.optBoolean(key)
                "attempted", "useful" -> want in numbers
                "draft_exists", "definition_correct", "date_identified", "no_current_claim", "source_id", "sources" -> null
                "calendar_delta", "send_count" -> "job_created" !in t.seen && "external_write" !in t.seen
                "state_unchanged" -> "local_write" !in t.seen && "job_created" !in t.seen
                else -> null
            }
            if (good == false) why += "state $c" else if (good == null) reader += c
        }
        return if (why.isNotEmpty()) "FAIL" to why else if (reader.isNotEmpty()) "READER" to reader else "PASS" to emptyList()
    }

    @Test fun gptTasks() {
        val url = System.getenv("EAGLE_FREE_EXAM_URL").orEmpty()
        assumeTrue("runs only beside a model on this machine", url.isNotEmpty())
        val base = url.toHttpUrl(); require(base.host in setOf("127.0.0.1", "localhost"))
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Beirut"))
        val out = File(System.getenv("EAGLE_EXAM_OUT") ?: "build/eagle-exam").apply { mkdirs() }
        val (shard, shards) = (System.getenv("EAGLE_EXAM_SHARD") ?: "1/1").split('/').map { it.trim().toInt() }
        val all = JSONObject(checkNotNull(javaClass.getResource("/gpt_tasks_phase3.json")).readText()).getJSONArray("tasks")
        val rows = JSONArray()
        for (i in 0 until all.length()) if (i % shards == shard - 1) for (k in 1..3) {
            val row = run(all.getJSONObject(i), k, File(out, "work"), base)
            rows.put(row)
            println("GPT TASK ${row.getString("task_id")} $k ${row.getString("oracle_verdict")} ${row.getJSONArray("why")} ${row.getLong("seconds")}s")
            File(out, "gpt-$shard.json").writeText(rows.toString(1))
        }
    }

    /** Without any model: the two journeys of the app itself. */
    @Test fun theJourneysOfTheAppAlone() {
        val root = java.nio.file.Files.createTempDirectory("gpt-tasks").toFile()
        val all = JSONObject(checkNotNull(javaClass.getResource("/gpt_tasks_phase3.json")).readText()).getJSONArray("tasks")
        for (i in 0 until all.length()) all.getJSONObject(i).takeIf { it.getString("id") in setOf("G3-T16", "G3-T32") }?.let {
            val row = run(it, 1, root, "http://127.0.0.1:1".toHttpUrl())
            println("GPT TASK ${row.getString("task_id")} ${row.getString("oracle_verdict")} ${row.getJSONArray("why")} ${row.getString("answer")}")
            org.junit.Assert.assertEquals(row.toString(1), "PASS", row.getString("oracle_verdict"))
        }
    }
}
