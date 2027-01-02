package org.ecangi.agent.iaaa.library

import android.content.Context
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.cleanv2.TemporaryChat
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.SourceSupportChecker
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.AnswerEnvelope
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.VerificationCodec
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.deepmemory.MemorySwitch
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.deepmemory.TextIndex
import org.ecangi.agent.iaaa.governance.ResultPrivacy
import org.ecangi.agent.iaaa.research.DeepResearchGate
import org.ecangi.agent.iaaa.research.ResearchTaskReport
import org.json.JSONArray
import org.json.JSONObject

/** Puts every research into the library by itself, whichever way it was done. Never in the way of the answer. */
internal object LibraryKeeper {
    /** Work that looks at one subject again and again keeps it under one [id], with the subject as its question. */
    class Under(val id: String, val question: String) : AbstractCoroutineContextElement(Under) {
        companion object Key : CoroutineContext.Key<Under>
    }

    /** An answer in the chat that read the web. */
    suspend fun fromChat(context: Context, question: String, answer: AgentAnswer, from: ChatProject?) {
        val under = coroutineContext[Under]
        val id = under?.id ?: answer.turn
        if (coroutineContext[TemporaryChat.Key] != null || MemorySwitch.off(context) || id.isEmpty()) return
        val kept = runCatching {
            val written = written(answer.text)
            entry(Asked(id, under?.question ?: question, from?.name), written?.answer ?: answer.text,
                written?.citations.orEmpty(), answer)
                ?.let { (item, pages) -> item.copy(chat = from?.chat.orEmpty()) to pages }
        }.getOrNull() ?: return
        LibraryOwed.keep(context, kept)
    }

    /** What was asked, the [id] it is kept under, and the project it belongs to. */
    class Asked(val id: String, val question: String, val project: String?)

    fun fromTask(context: Context, asked: Asked, report: ResearchTaskReport, answer: AgentAnswer) {
        if (MemorySwitch.off(context)) return
        val kept = runCatching {
            entry(asked, report.answer,
                VerificationCodec.decode(report.verification)?.validCitations?.values.orEmpty(), answer)
                ?.let { (item, pages) -> item.copy(complete = report.assessedComplete) to pages }
        }.getOrNull() ?: return
        LibraryOwed.keep(context, kept)
    }

    /** Names the earlier researches that bear on his question; the model opens one when it needs it. */
    suspend fun hinted(context: Context, question: String, messages: JSONArray): JSONArray {
        // projects do not mix: only what belongs to this one is brought up
        val project = coroutineContext[ChatProject]?.name
        val rows = if (MemorySwitch.off(context)) emptyList() else
            runCatching { near(ResearchLibrary.of(context).find(question, NAMED, project), question) }.getOrDefault(
                emptyList())
        val words = ResearchLibraryTool.hint(rows) ?: return messages
        return JSONArray(messages.toString()).put(JSONObject().put("role", "system").put("content", words))
    }

    /** One shared word is chance; a research that bears on it shares two, or all there are. */
    internal fun near(rows: List<LibraryRow>, question: String): List<LibraryRow> {
        val asked = TextIndex.tokens(question).toSet()
        return rows.filter { row ->
            val shared = TextIndex.tokens(row.question + " " + row.words).toSet().intersect(asked).size
            shared >= minOf(2, asked.size) && shared > 0
        }
    }

    private const val NAMED = 3

    /** Null when nothing was read on the web, or his own question holds a secret. */
    internal fun entry(asked: Asked, report: String,
                       quotes: Collection<CitedAnswerVerifier.Citation>, answer: AgentAnswer,
                       now: Long = System.currentTimeMillis()): Pair<LibraryItem, List<LibraryPage>>? {
        val pages = answer.toolResults.mapNotNull { record -> DeepResearchGate.page(record)?.let { page(it, now) } }
            .distinctBy { it.sourceId }
        val searched = answer.toolResults.any { it.name == "web_search" && it.success }
        val own = answer.toolResults.any(::readHisOwn)
        val nothing = pages.isEmpty() && (own || !searched)
        if (nothing || asked.question.isBlank() || SecretFilter.isSecret(asked.question)) return null
        val urls = pages.associate { it.sourceId to it.url }
        val texts = pages.associate { it.sourceId to it.text }
        val checker = SourceSupportChecker()
        // A quote is kept as a fact only when it really stands in the page it names.
        val facts = quotes.mapNotNull { cited ->
            val source = cited.sourceId.orEmpty()
            val quote = cited.quote.orEmpty()
            val url = urls[source]
            if (url == null || checker.checkLiteralQuote(source, quote, texts).status != "SUPPORTED") null
            else LibraryFact(quote, source, url)
        }.distinct()
        return LibraryItem(asked.id, now, asked.question, if (own) "" else report, facts,
            project = asked.project.orEmpty(),
            personal = answer.toolResults.any(::readHisMemory)) to pages
    }

    /** Mail, apps, files or notices of his: their words never enter what is kept as public knowledge. */
    private fun readHisOwn(record: ToolExecutionRecord): Boolean =
        record.success && ResultPrivacy.mayHoldPrivate(record.name) && record.name !in HIS_MEMORY

    private fun readHisMemory(record: ToolExecutionRecord): Boolean = record.success && (record.name in HIS_MEMORY &&
        (record.name != ResearchLibraryTool.NAME || ResearchLibraryTool.personal(record.output)))

    private val HIS_MEMORY = setOf("recall", "connect_dots", "forget", ResearchLibraryTool.NAME)

    private fun written(text: String): AnswerEnvelope? = (AnswerEnvelopeParser.parse(
        text) as? AnswerEnvelopeParser.Parsed.Ok)?.envelope

    private fun page(o: JSONObject, now: Long) =
        LibraryPage(o.getString("sourceId"), o.getString("url"), o.getString("text"), now)
}
