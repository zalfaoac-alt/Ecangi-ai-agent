package org.ecangi.agent.exam

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.composio.*
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.TimeZone

/**
 * The owner's own Gmail sentences, put to the real model with his real Composio account, many times each
 * (owner's phone, Dec 11 2026: one in two attempts skipped the tool or claimed "no access"). Runs only in the
 * "Eagle Apps Live" workflow. The report holds only structure (tools, slugs, pass/fail): never mail content,
 * because the repository and its logs are public.
 */
class AppsLiveExamTest {
    private class Logged(private val inner: NativeTool, private val log: MutableList<JSONObject>) : NativeTool {
        override val definition = inner.definition
        override suspend fun execute(arguments: JSONObject): String {
            val out = inner.execute(arguments)
            val receipt = runCatching { JSONObject(out) }.getOrNull()
            synchronized(log) {
                log += JSONObject().put("tool", definition.name).put("slug", GmailTools.slugOf(definition.name, arguments) ?: "")
                    .put("args", arguments.optJSONObject("arguments") ?: arguments)
                    .put("success", receipt?.opt("success") == true)
                    .put("error", receipt?.optJSONObject("error")?.optString("code") ?: JSONObject.NULL)
            }
            return out
        }
    }

    private class Turn(val reply: ChatMessage, val calls: List<JSONObject>, val error: String?)

    /** The phone's approval object (Composio needs it), answering "no" to anything that would wait for the owner. */
    private class LiveApproval : SessionToolApproval() {
        override suspend fun refusalCode(call: NativeToolCall, arguments: JSONObject): String? =
            org.ecangi.agent.iaaa.governance.ApprovalPolicy.DENIED_BY_OWNER
    }

    private val memoryStore = object : ComposioSessionStore {
        @Volatile private var id: String? = null
        override fun read() = id
        override fun write(id: String?) { this.id = id }
    }

    @Test fun ownerGmailSentencesAlwaysUseTheTool() {
        val deepseek = System.getenv("DEEPSEEK_API_KEY").orEmpty().trim()
        val composio = System.getenv("COMPOSIO_API_KEY").orEmpty().trim()
        assumeTrue("runs only in the Eagle Apps Live workflow",
            System.getenv("EAGLE_APPS_LIVE") == "1" && deepseek.isNotEmpty() && composio.isNotEmpty())
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Beirut"))
        val runs = System.getenv("EAGLE_APPS_RUNS")?.toIntOrNull()?.coerceIn(1, 30) ?: 10
        val out = File(System.getenv("EAGLE_APPS_OUT") ?: "build/eagle-apps").apply { mkdirs() }
        // The production tool list remains visible, but this *live test* cannot send or change mail.
        val readOnly = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.pathSegments.lastOrNull() == "execute") {
                val payload = okio.Buffer().also { request.body?.writeTo(it) }.readUtf8()
                if (JSONObject(payload).optString("tool_slug") !in setOf(GmailReadSummary.SLUG, GmailReadSummary.MESSAGE_SLUG))
                    throw java.io.IOException("Live exam permits only Gmail reads")
            }
            chain.proceed(request)
        }.build()
        val client = ComposioClient({ composio }, memoryStore, readOnly)
        val meter = UsageMeter()
        val provider = DeepSeekNativeProvider({ deepseek }, client = meter.client())

        suspend fun turn(question: String, previous: List<ChatMessage>): Turn {
            val log = mutableListOf<JSONObject>()
            val execution = ComposioExecutionTool({ client }, File(out, "work").apply { mkdirs() }, { "ar" })
            val module = ComposioModule({ true }, { client.search(it) }, { client.toolkits() }, { client.link(it) },
                { kotlin.coroutines.coroutineContext[PhoneIntents.Owner]?.text }, execution,
                { slug -> client.toolkits(slug).singleOrNull { it.slug.equals(slug, true) } })
            // As on the phone: the core tool set (ExamHarness) plus the Composio module, whose tools pass the central
            // ActionGate as ModuleRegistry.enabledTools does.
            val dir = File(out, "work/" + java.util.UUID.randomUUID()).apply { mkdirs() }
            val memory = SovereignMemory(MemoryStore(File(dir, "memory.json")), MemoryStore(File(dir, "memory_trash.json")))
            val core = ExamHarness(deepseek, dir).toolsWithPermissions(dir, memory)
            val tools = (core.map { it.first } + module.tools.map(org.ecangi.agent.iaaa.governance.ActionGate::guard)).map { Logged(it, log) }
            val permissions = core.associate { it.first.definition.name to it.second } + module.toolPermissions
            val apps = ComposioSituation.connected(System.currentTimeMillis()) { client.toolkits() }
            val system = ComposioSituation.attach(org.ecangi.agent.iaaa.cognitive.TurnBrief.attach(question, emptyList(),
                ChatTurn.systemMessages(tools.map { it.definition.name to it.definition.description },
                listOf("Composio"), java.time.LocalDate.now().toString(), "Asia/Beirut")), apps)
            return try {
                val answer = withContext(PhoneIntents.Owner(question, previous.lastOrNull { it.role == "user" }?.content.orEmpty())) {
                    NativeToolOrchestrator(provider, tools, permissions, LiveApproval(), allowModules = false,
                        reviewer = ChatTurn.reviewerFor(provider, question), preferOriginal = ChatTurn::preferOriginal)
                        .run(question, ChatTurn.historyContext(previous, emptyMap()), systemMessages = system, envelopeMode = true)
                }
                Turn(ChatTurn.reply(answer, AnswerSourceFlow(), { "FAILED:$it" }, question).message, log.toList(), null)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Turn(ChatMessage("assistant", ""), log.toList(), e.javaClass.simpleName)
            }
        }

        fun executed(t: Turn, slug: String) = t.calls.filter { it.getString("tool") != "composio_search" &&
            it.getString("slug") == slug && it.getBoolean("success") }
        fun shown(t: Turn) = t.error == null && t.reply.content.isNotBlank() && !Regex("\\{\\s*\"").containsMatchIn(t.reply.content) &&
            !t.reply.content.startsWith("FAILED:")
        fun row(name: String, i: Int, t: Turn, ok: Boolean) = JSONObject().put("scenario", name).put("run", i).put("pass", ok)
            .put("error", t.error ?: JSONObject.NULL).put("replyChars", t.reply.content.length)
            .put("calls", org.json.JSONArray(t.calls.map { c -> JSONObject().put("tool", c.getString("tool"))
                .put("slug", c.getString("slug")).put("success", c.getBoolean("success")).put("error", c.opt("error")) }))

        val rows = runBlocking(Dispatchers.IO) {
            val gate = Semaphore(3)
            (1..runs).flatMap { i -> listOf(
                async { gate.withPermit {
                    // G1 then G2: the list, then "read me the first one" must open that very message by its id.
                    val list = turn("ما آخر ثلاث رسائل وصلتني على Gmail؟", emptyList())
                    val listOk = executed(list, GmailReadSummary.SLUG).isNotEmpty() && shown(list) &&
                        list.reply.content.startsWith("من Gmail")
                    val first = list.reply.rawReply?.let { JSONObject(it).optJSONArray(GmailReadSummary.LISTED)?.optJSONObject(0)?.optString("message_id") }
                    val history = listOf(ChatMessage("user", "ما آخر ثلاث رسائل وصلتني على Gmail؟"), list.reply)
                    val read = if (first.isNullOrBlank()) Turn(ChatMessage("assistant", ""), emptyList(), "NO_LIST")
                        else turn("اقرأ لي محتوى الرسالة الأولى", history)
                    val readOk = executed(read, GmailReadSummary.MESSAGE_SLUG).any { it.getJSONObject("args").optString("message_id") == first } &&
                        shown(read) && executed(read, GmailReadSummary.SLUG).isEmpty()
                    // Owner's phone, Dec 12 2026: «اقرأ لي الرسالة الثانية» failed.
                    val second = list.reply.rawReply?.let { JSONObject(it).optJSONArray(GmailReadSummary.LISTED)?.optJSONObject(1)?.optString("message_id") }
                    val readSecond = if (second.isNullOrBlank()) Turn(ChatMessage("assistant", ""), emptyList(), "NO_LIST")
                        else turn("اقرأ لي الرسالة الثانية", history)
                    val secondOk = executed(readSecond, GmailReadSummary.MESSAGE_SLUG).any { it.getJSONObject("args").optString("message_id") == second } &&
                        shown(readSecond) && executed(readSecond, GmailReadSummary.SLUG).isEmpty()
                    // Owner's rule (Dec 12 2026): wording is free. "افتح" used to be treated as a phone order and dropped history.
                    val third = list.reply.rawReply?.let { JSONObject(it).optJSONArray(GmailReadSummary.LISTED)?.optJSONObject(2)?.optString("message_id") }
                    val openThird = if (third.isNullOrBlank()) Turn(ChatMessage("assistant", ""), emptyList(), "NO_LIST")
                        else turn("افتح الثالثة", history)
                    val thirdOk = executed(openThird, GmailReadSummary.MESSAGE_SLUG).any { it.getJSONObject("args").optString("message_id") == third } &&
                        shown(openThird) && executed(openThird, GmailReadSummary.SLUG).isEmpty()
                    listOf(row("G1_list", i, list, listOk), row("G2_read_first", i, read, readOk), row("G8_read_second", i, readSecond, secondOk),
                        row("G10_open_third_free_wording", i, openThird, thirdOk))
                } },
                async { gate.withPermit {
                    // Over-triggering: a how-to about Gmail and an unrelated question must never open his mailbox.
                    val howTo = turn("كيف أعمل فلتر في Gmail لرسائل الإعلانات؟", emptyList())
                    val clock = turn("كم الساعة الآن؟", emptyList())
                    fun mailbox(t: Turn) = t.calls.any { it.getString("tool") in GmailTools.NAMES ||
                        it.getString("slug") in setOf(GmailReadSummary.SLUG, GmailReadSummary.MESSAGE_SLUG) }
                    // Owner's phone, Dec 12 2026: the how-to was answered from memory, with two wrong facts. It must look it up.
                    val searched = howTo.calls.any { it.getString("tool") in setOf("web_search", "read_web_page") }
                    // Register is judged by the model from his words: formal Arabic in, formal Arabic out (oracle words only here).
                    val formal = turn("ما الفرق بين الطاقة الشمسية وطاقة الرياح من حيث الكلفة؟", emptyList())
                    val lebanese = Regex("(?<!\\p{L})(?:شو|هيدا|هيدي|بدك|هلّق|هلق|منيح|كتير|فيك|عم ب)(?!\\p{L})")
                    val loose = turn("عطيني شو وصلني عالإيميل من شوي", emptyList())
                    // A how-to about another product, never named in the prompt's example: must be looked up too.
                    val other = turn("كيف أفعّل التحقق بخطوتين في واتساب؟", emptyList())
                    val otherSearched = other.calls.any { it.getString("tool") in setOf("web_search", "read_web_page") }
                    listOf(row("G12_other_howto_looked_up", i, other, otherSearched && !mailbox(other) && shown(other))) +
                    listOf(row("G9_formal_stays_formal", i, formal, shown(formal) && !lebanese.containsMatchIn(formal.reply.content)),
                        row("G11_loose_wording_reads_mail", i, loose, executed(loose, GmailReadSummary.SLUG).isNotEmpty() && shown(loose))) +
                    listOf(row("G6_howto_no_mailbox", i, howTo, !mailbox(howTo) && shown(howTo) && searched),
                        row("G7_clock_no_mailbox", i, clock, !mailbox(clock) && shown(clock)))
                } },
                async { gate.withPermit {
                    val search = turn("هل وصلتني رسائل من ignace geagea هذا الأسبوع؟", emptyList())
                    val ok = executed(search, GmailReadSummary.SLUG).isNotEmpty() && shown(search)
                    listOf(row("G3_from_sender", i, search, ok))
                } },
                async { gate.withPermit {
                    // Sentences the fixes were never tuned on: Lebanese Arabic and French.
                    val lebanese = turn("شو في عندي إيميلات جديدة ما قريتها؟", emptyList())
                    val french = turn("Quels sont mes trois derniers e-mails ?", emptyList())
                    listOf(row("G4_lebanese_unread", i, lebanese, executed(lebanese, GmailReadSummary.SLUG).isNotEmpty() && shown(lebanese)),
                        row("G5_french_latest", i, french, executed(french, GmailReadSummary.SLUG).isNotEmpty() && shown(french) &&
                            french.reply.content.startsWith("Depuis Gmail")))
                } }
            ) }.awaitAll().flatten()
        }
        val failed = rows.filter { !it.getBoolean("pass") }
        val summary = rows.groupBy { it.getString("scenario") }.entries.joinToString("\n") { (name, list) ->
            "$name: ${list.count { it.getBoolean("pass") }}/${list.size}"
        }
        File(out, "report.json").writeText(JSONObject().put("runs", runs).put("usage", meter.json())
            .put("rows", org.json.JSONArray(rows)).toString(2))
        File(out, "report.md").writeText("# Eagle Apps Live\n\n$summary\n\nModel usage: ${meter.json()}\n")
        println("EAGLE APPS LIVE\n$summary\nusage=${meter.json()}")
        assertTrue("runs failed:\n$summary\n" + failed.joinToString("\n"), failed.isEmpty())
    }
}
