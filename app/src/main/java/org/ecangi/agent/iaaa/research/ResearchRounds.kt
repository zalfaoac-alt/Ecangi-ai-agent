package org.ecangi.agent.iaaa.research

import java.time.Year
import java.util.Locale
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.SourceSupportChecker
import org.ecangi.agent.iaaa.ask
import org.ecangi.agent.iaaa.cite.ClaimEvidence
import org.ecangi.agent.iaaa.cite.EvidenceDoubts
import org.ecangi.agent.iaaa.cite.SemanticSupport
import org.ecangi.agent.iaaa.progress.Steering
import org.ecangi.agent.iaaa.progress.WorkWatch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The gathering half of [DeepResearchEngine]: plan searches, search, read, extract, then the same for what that opened.
 * Every stage takes all open directions together, so what does not wait for another step runs beside it. What a stage
 * found is added in the planned order, never in the order of arrival: a repeated run makes exactly the same steps.
 * Planning and extraction use the fast mode, since every quote is checked against its page; the report thinks deeply.
 */
internal class ResearchRounds(
    private val calls: ResearchCalls, private val search: NativeTool, private val read: NativeTool,
    private val limits: Limits, private val watch: WorkWatch = WorkWatch.Silent
) {
    data class Limits(val pagesPerQuery: Int, val pageChars: Int, val toolCalls: Int, val lanes: Int)
    private class Branch(val direction: String, val width: Int)
    private class Plan(val query: DeepResearchPrompts.Query, val width: Int) {
        val urls = ArrayDeque<String>()
        val pages = mutableListOf<DeepResearchEngine.Page>()
        var attempts = 0
    }

    val learnings = mutableListOf<DeepResearchEngine.Learning>()
    val measurements = mutableListOf<ResearchMeasurements.Row>()
    private val visited = mutableSetOf<String>()
    private val searched = mutableSetOf<String>()
    /** What he orders while it runs. */
    val steering = Steering(watch)
    private val over get() = calls.refused || steering.finish || calls.toolCalls >= limits.toolCalls

    suspend fun research(question: String, direction: String, width: Int, depth: Int) {
        var open = listOf(Branch(direction, width))
        var left = depth
        while (left > 0) {
            val changed = steering.look().map { Branch("The owner now asks for this: $it", width) }
            // What he adds before the last round still gets a second look of its own.
            open = if (left > 1 || changed.isEmpty() || over) changed + open
                else round(steering.request(question), changed, last = false) + open
            if (open.isEmpty() || over) return
            open = round(steering.request(question), open, last = left == 1)
            left--
        }
    }

    private suspend fun round(question: String, branches: List<Branch>, last: Boolean): List<Branch> {
        val known = learnings.map { it.text }
        val answers = calls.askAll(branches.map {
            DeepResearchPrompts.queries(question, it.direction, it.width, known)
        })
        if (calls.refused) return emptyList()
        val plans = branches.zip(answers).flatMap { (branch, answer) ->
            DeepResearchPrompts.typedQueries(answer, branch.width).sortedByDescending { it.counter }
                .filter { searched.add(it.text.lowercase(Locale.ROOT)) }.map { Plan(it, branch.width) }
        }
        plans.forEach { watch.planned(it.query.goal) }
        val tried = mutableListOf<Plan>()
        while (tried.size < plans.size && !over) {
            val next = plans.drop(tried.size).take(affordable())
            watch.looking(next.first().query.goal)
            find(next)
            tried += next
        }
        val readable = tried.filter { it.pages.isNotEmpty() }
        val replies = calls.askAll(readable.map {
            DeepResearchPrompts.extract(question, it.query.text, it.query.goal, it.pages, limits.pageChars)
        })
        val extracted = readable.zip(replies).toMap()
        val before = learnings.size
        val opened = tried.map { plan -> learn(plan, extracted[plan]) }
        if (tried.isNotEmpty() && learnings.size == before)
            watch.blocked(tr("لم أجد في هذه الجولة ما يُعتمد عليه، فأغيّر زاوية البحث."))
        return if (last) emptyList() else opened.filterNotNull()
    }

    /** A search is worth its call only when a page can still be read after it. */
    private fun affordable(): Int {
        val each = 1 + limits.pagesPerQuery
        return (limits.toolCalls - calls.toolCalls + each - 1) / each
    }

    /** Keeps what the page really says and returns where to look next, null when nothing is left to ask. */
    private fun learn(plan: Plan, reply: String?): Branch? {
        val (found, followUps) = DeepResearchPrompts.parseExtract(reply)
        val verified = found.mapNotNull { verified(it, plan.pages) }
        learnings += verified
        val goal = plan.query.goal
        val news = DeepResearchPrompts.news(reply)
        // A part that gave something says what, also when the model wrote no line about it; one that gave nothing says nothing.
        watch.closed(goal, verified.firstOrNull()?.let { news?.first ?: it.text }.orEmpty(), verified.isNotEmpty() && news?.second == true)
        return when {
            verified.isEmpty() -> Branch("Nothing verifiable was found for: $goal (query: ${plan.query.text}). Try a " +
                "different angle: another language (that of the country, institution or original document), the " +
                "primary or official source, or evidence against the expected answer.", 1)
            followUps.isEmpty() -> null
            else -> Branch("Previous goal: $goal\nFollow-up directions:\n" + followUps.joinToString("\n") { "- $it" },
                (plan.width + 1) / 2)
        }
    }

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
        else l.copy(url = page.url, quote = quote, stated = veto == null && SemanticSupport.literallyStated(l.text, listOf(quote)))
    }

    /** Searches, then reads the first pages of each search; a page that cannot be read is replaced by the next one. */
    private suspend fun find(plans: List<Plan>) {
        val found = calls.toolAll(plans.map { plan ->
            search to JSONObject().put("query", plan.query.text)
                .apply { if (plan.query.counter) put("purpose", "counter") }
        })
        plans.zip(found).forEach { (plan, record) ->
            val hits = record?.let(DeepResearchGate::receipt)?.optJSONArray("results") ?: JSONArray()
            (0 until hits.length()).mapNotNullTo(plan.urls) { i ->
                hits.optJSONObject(i)?.optString("url")?.takeIf { it.startsWith("https://") }
            }
        }
        var picked = pick(plans)
        while (picked.isNotEmpty()) {
            watch.reading(picked.map { (_, url) -> java.net.URI.create(url).host }.distinct().joinToString(", "))
            val receipts = calls.toolAll(picked.map { (_, url) -> read to JSONObject().put("url", url) })
            picked.zip(receipts).forEach { (choice, record) ->
                record?.let(DeepResearchGate::page)?.let { choice.first.pages += page(it) }
            }
            picked = pick(plans)
        }
    }

    /** One page of each search in turn, so a small budget is shared between them. */
    private fun pick(plans: List<Plan>): List<Pair<Plan, String>> {
        val picked = mutableListOf<Pair<Plan, String>>()
        val wanted = plans.associateWith { limits.pagesPerQuery - it.pages.size }
        for (turn in 1..limits.pagesPerQuery) for (plan in plans) {
            val may = turn <= wanted.getValue(plan) && plan.attempts < 2L * limits.pagesPerQuery &&
                calls.toolCalls + picked.size < limits.toolCalls
            val url = if (may) unseen(plan) else null
            if (url != null) { plan.attempts++; picked += plan to url }
        }
        return picked
    }

    private fun unseen(plan: Plan): String? {
        while (plan.urls.isNotEmpty()) {
            val url = plan.urls.removeFirst()
            if (DeepResearchGate.urlKey(url)?.let(visited::add) == true) return url
        }
        return null
    }

    private fun page(o: JSONObject): DeepResearchEngine.Page {
        val declared = o.optJSONObject("declared")
        return DeepResearchEngine.Page(o.getString("sourceId"), o.getString("url"), o.getString("text"),
            declared?.let { m -> m.keys().asSequence().joinToString("; ") { "$it: ${m.optString(it)}" } }.orEmpty(),
            declared?.optString("publisher").orEmpty())
    }
}
