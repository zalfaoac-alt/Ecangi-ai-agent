package org.ecangi.agent.iaaa.research

import java.time.Year
import java.util.Locale
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.SourceSupportChecker
import org.ecangi.agent.iaaa.cite.ClaimEvidence
import org.ecangi.agent.iaaa.cite.EvidenceDoubts
import org.ecangi.agent.iaaa.cite.SemanticSupport
import org.ecangi.agent.iaaa.progress.Steering
import org.ecangi.agent.iaaa.progress.WorkWatch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The gathering half of [DeepResearchEngine]: make a plan, look for every open part of it, read, judge how far each
 * part has come, and go on with those still open. All open parts are taken together, so what does not wait for another
 * step runs beside it. What a stage found is added in the planned order, never in the order of arrival: a repeated run
 * makes exactly the same steps. Planning and extraction use the fast mode, since every quote is checked against its
 * page; the report thinks deeply.
 */
internal class ResearchRounds(
    private val calls: ResearchCalls, private val search: NativeTool, private val read: NativeTool,
    private val limits: Limits, private val watch: WorkWatch = WorkWatch.Silent
) {
    /** [toolCalls]: what the caller still allows; his budget and his Stop act on their own. */
    data class Limits(val toolCalls: Int, val lanes: Int)
    private class Look(val part: ResearchPlan.Part, val query: DeepResearchPrompts.Query) {
        val hits = mutableListOf<ResearchPlanPrompts.Hit>()
        val urls = ArrayDeque<String>()
        val pages = mutableListOf<DeepResearchEngine.Page>()
        var wanted = 0
        var attempts = 0
    }

    val plan = ResearchPlan()
    val learnings: List<DeepResearchEngine.Learning> get() = found
    private val found = mutableListOf<DeepResearchEngine.Learning>()
    val measurements = mutableListOf<ResearchMeasurements.Row>()
    private val visited = mutableSetOf<String>()
    private val searched = mutableSetOf<String>()
    /** What he orders while it runs. */
    val steering = Steering(watch)
    private val over get() = calls.refused || steering.finish || calls.toolCalls >= limits.toolCalls

    /** [earlier]: what the library already holds on this subject, in words; empty when nothing. */
    suspend fun research(question: String, earlier: String = "") {
        val draft = ResearchPlanPrompts.draft(calls.askAll(listOf(ResearchPlanPrompts.plan(question, earlier)))
            .single())
        draft.parts.ifEmpty { listOf(question) }.forEach { add(it) }
        if (draft.parts.isNotEmpty() && !over)
            ResearchPlanPrompts.left(calls.askAll(listOf(ResearchPlanPrompts.forgotten(question, draft.parts)))
                .single()).forEach { add(it) }
        if (draft.reread.isNotEmpty() && !over) again(question, draft.reread)
        finish(question)
    }

    /** One more part, asked for by him or by the review of the report, and the work on it. */
    suspend fun more(question: String, asks: List<String>) {
        asks.forEach { add(it) }
        finish(question)
    }

    private fun add(ask: String, own: Boolean = true) { plan.add(ask, own)?.let { watch.planned(it.ask) } }

    private suspend fun finish(question: String) {
        while (true) {
            steering.look().forEach { add("The owner now asks for this: $it") }
            val open = plan.open
            if (open.isEmpty() || over) return
            val asked = steering.request(question)
            round(asked, open)
            if (calls.refused) return
            val judge = ResearchPlanPrompts.judge(asked, plan)
            var verdict = calls.askAll(listOf(judge)).single()
            // A judgement that cannot be read is asked for once more: without one nothing counts as answered.
            if (ResearchPlanPrompts.verdict(verdict) == null && !over) verdict = calls.askAll(listOf(judge)).single()
            plan.judged(verdict, open).forEach { watch.planned(it.ask) }
            open.filter { it.state != ResearchPlan.State.OPEN }.forEach { watch.closed(it.ask) }
        }
    }

    private suspend fun round(question: String, open: List<ResearchPlan.Part>) {
        val answers = calls.askAll(open.map { part ->
            DeepResearchPrompts.queries(question, part.ask, part.next, part.found.map { it.text })
        })
        if (calls.refused) return
        val looks = open.zip(answers).flatMap { (part, answer) ->
            DeepResearchPrompts.typedQueries(answer).sortedByDescending { it.counter }
                .filter { searched.add(it.key.lowercase(Locale.ROOT)) }.map { Look(part, it) }
        }
        looks.forEach { it.part.searches += it.query.text }
        val tried = mutableListOf<Look>()
        while (tried.size < looks.size && !over) {
            val next = looks.drop(tried.size).take(affordable())
            watch.looking(next.first().query.goal)
            find(question, next)
            tried += next
        }
        looks.drop(tried.size).forEach { it.part.cut = true }
        extract(question, open, tried)
    }

    /** A page of an earlier research is read as it stands today, like any other. */
    private suspend fun again(question: String, urls: List<String>) {
        val part = plan.parts.first()
        val look = Look(part, DeepResearchPrompts.Query(part.ask, part.ask, false))
        look.urls += urls
        look.wanted = urls.size
        reading(listOf(look))
        extract(question, plan.parts, listOf(look))
        part.rounds = 0
        part.dry = 0
    }

    private suspend fun extract(question: String, open: List<ResearchPlan.Part>, tried: List<Look>) {
        val asks = open.map { it.ask }
        val work = tried.flatMap { look -> PagePieces.of(look.pages).map { look to it } }
        val replies = calls.askAll(work.map { (look, pages) ->
            DeepResearchPrompts.extract(question, look.query.text, look.query.goal, pages, asks)
        })
        val before = open.associateWith { it.found.size }
        work.zip(replies).forEach { (job, reply) -> learn(job.first, open, reply) }
        open.forEach { part ->
            part.rounds++
            part.dry = if (part.found.size > before.getValue(part)) 0 else part.dry + 1
        }
        if (tried.isNotEmpty() && open.all { it.found.size == before.getValue(it) })
            watch.blocked(tr("لم أجد في هذه الجولة ما يُعتمد عليه، فأغيّر زاوية البحث."))
    }

    /** A search is worth its call only when a page can still be read after it. */
    private fun affordable(): Int = ((limits.toolCalls.toLong() - calls.toolCalls + 1) / 2).coerceIn(
        1L, Int.MAX_VALUE.toLong()).toInt()

    /** Keeps what the pages really say, under the part it answers. */
    private fun learn(look: Look, open: List<ResearchPlan.Part>, reply: String?) {
        val (said, followUps) = DeepResearchPrompts.parseExtract(reply)
        val verified = said.mapNotNull { l -> verified(l, look.pages)?.let { it to (open.getOrNull(l.part - 1) ?:
            look.part) } }
            // One passage may answer several parts: it is known once, and stands under each part it answers.
            .filter { (l, part) -> part.found.none { same(it, l) } }
        verified.forEach { (learning, part) ->
            val known = found.firstOrNull { same(it, learning) }
            part.found += known ?: learning.also { found += it }
        }
        look.part.ideas += followUps
        val news = DeepResearchPrompts.news(reply)
        // A part that gave something says what, also when the model wrote no line about it; one that gave nothing says
        // nothing.
        verified.firstOrNull()?.let { (learning, part) -> watch.found(part.ask, news?.first ?: learning.text,
            news?.second == true) }
    }

    private fun same(a: DeepResearchEngine.Learning, b: DeepResearchEngine.Learning) =
        a.sourceId == b.sourceId && a.quote == b.quote && a.text == b.text

    private fun verified(l: DeepResearchEngine.Learning,
                         pages: List<DeepResearchEngine.Page>): DeepResearchEngine.Learning? {
        val checker = SourceSupportChecker()
        val page = pages.firstOrNull { it.sourceId == l.sourceId }
            ?.takeIf {
                checker.checkLiteralQuote(l.sourceId, l.quote, mapOf(l.sourceId to it.text)).status == "SUPPORTED"
            }
        val quote = page?.let { p -> checker.sentenceContext(p.text, l.quote)?.takeIf { it.complete }?.text }
        if (page == null || quote == null) return null
        ResearchMeasurements.measured(l.measurement, page, quote)?.let { measurements += it }
        // A quote that exists is not a learning that is verified: a learning its own quote contradicts is dropped,
        // and one whose wording the quote does not contain is kept only as "the quote says…" (stated = false).
        // A doubt about wording alone drops nothing: the quote then speaks for itself.
        val veto = ClaimEvidence.veto(l.text, listOf(quote), listOf(page.text), Year.now().value)
        return if (veto != null && !EvidenceDoubts.isWording(veto)) null
        else l.copy(url = page.url, quote = quote, around = PagePieces.around(page.text, quote), about = page.about,
            unread = page.unread,
            stated = veto == null && SemanticSupport.literallyStated(l.text, listOf(quote)))
    }

    /** Searches, lets the mind choose what is worth reading, and reads it. */
    private suspend fun find(question: String, looks: List<Look>) {
        val receipts = calls.toolAll(looks.map { look -> search to look.query.arguments() })
        val seen = visited.toMutableSet()
        looks.zip(receipts).forEach { (look, record) ->
            val hits = record?.let(DeepResearchGate::receipt)?.optJSONArray("results") ?: JSONArray()
            (0 until hits.length()).mapNotNullTo(look.hits) { i ->
                val hit = hits.optJSONObject(i)
                val url = hit?.optString("url").orEmpty()
                if (!url.startsWith("https://") || DeepResearchGate.urlKey(url)?.let(seen::add) != true) null
                else ResearchPlanPrompts.Hit(url, hit?.optString("title").orEmpty(), hit?.optString("snippet")
                    .orEmpty())
            }
        }
        choose(question, looks.filter { it.hits.isNotEmpty() })
        reading(looks)
    }

    /** The chosen pages come first; the others stay in reserve for one that cannot be read. */
    private suspend fun choose(question: String, looks: List<Look>) {
        val all = looks.sumOf { it.hits.size }
        val reply = if (all <= FEW || over) null else
            calls.askAll(listOf(ResearchPlanPrompts.choose(question, looks.map { it.query.goal to it.hits }))).single()
        val chosen = ResearchPlanPrompts.chosen(reply, all)
        var n = 0
        looks.forEach { look ->
            val (first, rest) = look.hits.map { it.url to (chosen == null || ++n in chosen) }.partition { it.second }
            look.urls += (first + rest).map { it.first }
            look.wanted = if (chosen == null && all > FEW) minOf(FEW, first.size) else first.size
        }
    }

    private suspend fun reading(looks: List<Look>) {
        var picked = pick(looks)
        while (picked.isNotEmpty()) {
            watch.reading(picked.map { (_, url) -> hostOf(url) }.distinct().joinToString(", "))
            val receipts = calls.toolAll(picked.map { (_, url) -> read to JSONObject().put("url", url) })
            picked.zip(receipts).forEach { (choice, record) ->
                record?.let(DeepResearchGate::page)?.let { choice.first.pages += page(it) }
            }
            picked = pick(looks)
        }
    }

    /** One page of each search in turn, so a small budget is shared between them. */
    private fun pick(looks: List<Look>): List<Pair<Look, String>> {
        val picked = mutableListOf<Pair<Look, String>>()
        val wanted = looks.associateWith { it.wanted - it.pages.size }
        for (turn in 1..(wanted.values.maxOrNull() ?: 0)) for (look in looks) {
            val may = turn <= wanted.getValue(look) && look.attempts < 2L * look.wanted && look.urls.isNotEmpty()
            if (may && calls.toolCalls + picked.size >= limits.toolCalls) { look.part.cut = true; return picked }
            val url = if (may) unseen(look) else null
            if (url != null) { look.attempts++; picked += look to url }
        }
        return picked
    }

    private fun unseen(look: Look): String? {
        while (look.urls.isNotEmpty()) {
            val url = look.urls.removeFirst()
            if (DeepResearchGate.urlKey(url)?.let(visited::add) == true) return url
        }
        return null
    }

    private fun page(o: JSONObject): DeepResearchEngine.Page {
        val declared = o.optJSONObject("declared")
        return DeepResearchEngine.Page(o.getString("sourceId"), o.getString("url"), o.getString("text"),
            declared?.let { m -> m.keys().asSequence().joinToString("; ") { "$it: ${m.optString(it)}" } }.orEmpty(),
            declared?.optString("publisher").orEmpty(), DeepResearchGate.unread(o))
    }

    /** Up to this many results are read without asking first which are worth it; also the fallback for each search. */
    private companion object { const val FEW = 2 }
}
