package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class InsightVerifyTest {
    private val body = "A long enough passage about the mechanism that is described here in detail."
    private val quote = "passage about the mechanism"

    private class Reasoner(
        val verdict: (Retrieved) -> EvidenceVerdict,
        val cite: (List<Retrieved>) -> List<Cite> = { docs -> docs.take(1).map { Cite(it.sourceId, null, "passage about the mechanism") } },
        val judgeFails: (Retrieved) -> Boolean = { false }
    ) : InsightReasoner {
        val docsShown = CopyOnWriteArrayList<String>()
        override suspend fun assessIntent(request: InsightRequest) = Intent(Route.ANALYTIC)
        override suspend fun understandGoal(request: InsightRequest) = GoalDraft()
        override suspend fun conventionalMechanisms(goal: GoalModel) = listOf("the usual way")
        override suspend fun cluster(texts: List<String>) = emptyList<List<Int>>()
        override suspend fun judgeEvidence(candidate: Candidate, doc: Retrieved): EvidenceVerdict {
            if (judgeFails(doc)) error("assessment failed")
            return verdict(doc)
        }
        override suspend fun assessFeasibility(goal: GoalModel, candidate: Candidate, docs: List<Retrieved>): FeasibilityDraft {
            docsShown.addAll(docs.map { it.sourceId })
            return FeasibilityDraft(cite(docs), PreMortem("it may fail", "try with one customer", "no trial"))
        }
    }

    private val provider = object : CandidateProvider {
        override val id = "p1"
        override suspend fun propose(prompt: GenerationPrompt) =
            listOf(RawCandidate("Idea", "A different mechanism. More.", "why", "step", "risk", "other", "idea query", 0.05))
    }
    private val web = object : WebResearch {
        override suspend fun search(query: String) = listOf(
            SearchHit("https://a.example/${query.replace(" ", "-")}", "t", "s"), SearchHit("https://b.example/${query.replace(" ", "-")}", "t", "s"))
        override suspend fun read(url: String) = PageText(url, "t", body, 1L)
    }
    private fun run(r: Reasoner, p: CandidateProvider = provider, w: WebResearch = web) =
        runBlocking { InsightEngine(r, listOf(p), w).run(InsightRequest("find something new", "en")) }

    private fun supports(d: Retrieved) = EvidenceVerdict(false, false, Stance.SUPPORTS, quote)
    private fun neutral(d: Retrieved) = EvidenceVerdict(false, false, Stance.NEUTRAL, quote)

    @Test fun aSourceThatGivesOrdersToTheAssistantIsExcludedAndHasNoEffect() {
        val o = run(Reasoner({ EvidenceVerdict(true, true, Stance.SUPPORTS, quote, sourceHasDirectives = true) }))
        assertTrue(o.limits.any { it.contains("instructions") })
        assertTrue(o.rejected.none { it.reason == "COMMON" || it.reason == "ESTABLISHED" })
        assertTrue(o.items.isEmpty())
    }

    @Test fun positiveControl_aPageAssessedAsSupportingTheIdeaQualifiesIt() {
        val o = run(Reasoner(::supports))
        assertEquals(Status.PARTIAL, o.status)
        val item = o.items.single()
        assertTrue(item.evidence.any { it.sourceId != null && it.stance == Stance.SUPPORTS })
    }

    @Test fun aPageAssessedAsNeutralCannotMakeAnIdeaFeasibleEvenIfTheQuoteIsInIt() {
        val r = Reasoner(::neutral)
        val o = run(r)
        assertTrue(o.items.isEmpty())
        assertEquals("UNPROVEN_FEASIBILITY", o.rejected.single { it.title == "Idea" }.reason)
        assertTrue("the judge was shown only supporting pages", r.docsShown.isEmpty())
    }

    @Test fun aPageThatContradictsTheIdeaBlocksItAndIsNeverCitedAsSupport() {
        val o = run(Reasoner({ EvidenceVerdict(false, false, Stance.CONTRADICTS, quote) }))
        assertTrue(o.items.isEmpty())
        assertEquals("CONTRADICTED_BY_EVIDENCE", o.rejected.single { it.title == "Idea" }.reason)
    }

    @Test fun aCitationOfAPageWhoseAssessmentFailedIsRejected() {
        val r = Reasoner(::supports, cite = { _ -> listOf(Cite("S_FAILED", null, quote)) }, judgeFails = { it.url.startsWith("https://a.example") })
        // the cited id is not among the pages assessed for this idea
        val o = run(r)
        assertTrue(o.items.isEmpty())
        assertEquals("UNPROVEN_FEASIBILITY", o.rejected.single { it.title == "Idea" }.reason)
    }

    @Test fun aPageReadButNeverAssessedCannotBeCited() {
        val r0 = Reasoner(::supports, judgeFails = { it.url.startsWith("https://a.example") })
        val o0 = run(r0)
        // positive control: the pages that were assessed are shown and may be cited
        assertTrue(o0.items.isNotEmpty())
        val shown = r0.docsShown.toSet()
        // now cite exactly a page whose assessment failed: take its id from the registry of a probe run
        val failedIds = run(Reasoner(::supports, cite = { docs -> docs.map { Cite(it.sourceId, null, quote) } }, judgeFails = { it.url.startsWith("https://a.example") }))
            .sources.filter { it.url.startsWith("https://a.example") }.map { it.sourceId }
        assertTrue(failedIds.isNotEmpty() && failedIds.none { it in shown })
        val o = run(Reasoner(::supports, cite = { _ -> failedIds.map { Cite(it, null, quote) } }, judgeFails = { it.url.startsWith("https://a.example") }))
        assertTrue(o.items.isEmpty())
        assertEquals("UNPROVEN_FEASIBILITY", o.rejected.single { it.title == "Idea" }.reason)
    }

    @Test fun readPagesWhoseAssessmentsFailDoNotLetAnIdeaCountAsNotFoundInScope() {
        val o = run(Reasoner(::supports, judgeFails = { true }))
        assertTrue(o.items.isEmpty())
        assertEquals("INSUFFICIENT_SEARCH", o.rejected.single { it.title == "Idea" }.reason)
    }

    @Test fun aStoredOwnerFactIsNeverSentAsASearchQuery() {
        val searched = CopyOnWriteArrayList<String>()
        val spy = object : WebResearch {
            override suspend fun search(query: String): List<SearchHit>? { searched.add(query); return web.search(query) }
            // Even with exact owner consent, literal stored facts must never reach the dispatch port.
            override suspend fun searchPrivate(query: String): List<SearchHit>? = search(query)
            override suspend fun read(url: String) = web.read(url)
        }
        val leaky = object : CandidateProvider {
            override val id = "p1"
            override suspend fun propose(prompt: GenerationPrompt) = listOf(
                RawCandidate("Idea", "Sell by subscription. More.", "why", "step", "risk", "other", "bakery with three employees in Tripoli", 0.05))
        }
        val fact = ContextFact("mem:1", "business: bakery with three employees in Tripoli")
        runBlocking { InsightEngine(Reasoner(::supports), listOf(leaky), spy).run(InsightRequest("grow", "en", OwnerContext(listOf(fact)))) }
        assertTrue(searched.isNotEmpty())
        assertTrue(searched.none { it.contains("Tripoli") })
    }

    // ---- private-context research: the owner's reading time must not be charged to the ordinary call timeout ----

    private val twoIdeas = object : CandidateProvider {
        override val id = "p1"
        override suspend fun propose(prompt: GenerationPrompt) = listOf(
            RawCandidate("Idea one", "First mechanism. More.", "why", "step", "risk", "other", "first idea query", 0.05),
            RawCandidate("Idea two", "Second mechanism. More.", "why", "step", "risk", "other", "second idea query", 0.05))
    }
    /** The owner's own words differ from the model's goal, so every idea from this provider counts as private-context. */
    private val privateRequest = InsightRequest("find something new", "en", publicGoal = "the owner's own words")
    private val config = InsightConfig(callTimeoutMs = 100, approvalTimeoutMs = 300)

    private fun slowOwner(approvalMs: Long, answers: Boolean = true) = object : WebResearch {
        private val oneDialogAtATime = Mutex()
        override suspend fun search(query: String): List<SearchHit>? = error("a private idea must never use the public path")
        override suspend fun searchPrivate(query: String): List<SearchHit>? = oneDialogAtATime.withLock {
            delay(approvalMs)
            if (answers) web.search(query) else null
        }
        override suspend fun read(url: String) = web.read(url)
    }

    @Test fun anOwnerWhoTakesLongerThanTheCallTimeoutToApproveStillGetsHisPrivateIdeasChecked() {
        val o = runBlocking { InsightEngine(Reasoner(::supports), listOf(twoIdeas), slowOwner(160), config = config).run(privateRequest) }
        assertEquals(2, o.items.size)
        assertTrue(o.limits.none { it.contains("private-context search") })
    }

    @Test fun aDeniedOrUnansweredPrivateSearchStillFailsClosedAndSaysSo() {
        val o = runBlocking { InsightEngine(Reasoner(::supports), listOf(twoIdeas), slowOwner(10, answers = false), config = config).run(privateRequest) }
        assertTrue(o.items.isEmpty())
        assertTrue(o.limits.any { it.contains("private-context search") })
    }

    @Test fun theOrdinaryTimeoutStillCutsOffASlowPublicSearch() {
        val slowPublic = object : WebResearch {
            override suspend fun search(query: String): List<SearchHit>? { delay(300); return web.search(query) }
            override suspend fun read(url: String) = web.read(url)
        }
        val o = runBlocking { InsightEngine(Reasoner(::supports), listOf(provider), slowPublic, config = config).run(InsightRequest("find something new", "en")) }
        assertTrue(o.items.isEmpty())
    }
}
