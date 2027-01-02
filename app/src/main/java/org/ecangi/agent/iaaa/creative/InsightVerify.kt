package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.CancellationException

// Stages E (external novelty check), F (feasibility and pre-mortem) and G+H (selection and ranking) of the Insight
// Engine.

    // ---- E: external novelty check ----

internal suspend fun InsightEngine.Run.verify(m: Merged): Verified {
        val c = m.head
        val queries = listOf(c.raw.searchQuery.ifBlank { c.raw.title }, c.raw.mechanism.substringBefore('.').take(160))
            .map { it.trim().take(180) }.filter { it.isNotEmpty() }.distinct()
            .filter { q ->
                val leaks = Text.leaksOwnerFact(q, request.context.facts)
                if (leaks) trace.note("search", "query not sent: it repeats a stored owner fact")
                !leaks
            }
        var searchesOk = 0
        val pages = LinkedHashMap<String, Retrieved>()
        val verdicts = ArrayList<Pair<Retrieved, EvidenceVerdict>>()
        for (q in queries) {
            val hits = attempt(Guard.Kind.SEARCH, "search",
                // A private search has two bounds of its own, one for the owner's answer and one for the network.
                timeoutMs = if (c.privateResearch) null else env.config.callTimeoutMs) {
                if (c.privateResearch) env.research.searchPrivate(q) else env.research.search(q)
            }
            if (hits == null) {
                if (c.privateResearch)
                    limits.add("A private-context search was withheld or unavailable; " +
                        "exact owner approval is required.")
                continue
            }
            searchesOk += 1
            hits.take(env.config.hitsPerQuery).forEach { h -> registry.register(h.url, h.title, h.snippet, Basis.SNIPPET_ONLY, env.clock()) }
            for (h in hits.take(env.config.pagesPerQuery)) {
                val page = attempt(Guard.Kind.PAGE, "read") { env.research.read(h.url) } ?: continue
                val doc = registry.register(page.url, page.title.ifBlank { h.title }, page.text.take(env.config.pageChars), Basis.PAGE_READ, page.retrievedAtMs)
                if (pages.containsKey(doc.sourceId) || doc.sourceId in quarantined) continue
                pages[doc.sourceId] = doc
                val full = registry.get(doc.sourceId) ?: doc
                val verdict = attempt(Guard.Kind.REASONER, "evidence") { env.reasoner.judgeEvidence(c, full) } ?: continue
                if (verdict.sourceHasDirectives) {
                    quarantined.add(full.sourceId)
                    trace.note("evidence", "source ${full.sourceId} contained instructions to the agent: excluded, zero effect")
                    limits.add("A source contained instructions aimed at the assistant; it was excluded and had no effect.")
                } else verdicts.add(full to verdict)
            }
        }
        return Rules.classify(env.config, m, queries.size, searchesOk, pages.values.toList(), verdicts)
    }

    // ---- F: feasibility and pre-mortem ----

internal suspend fun InsightEngine.Run.feasibility(g: GoalModel, v: Verified): Judged {
        val c = v.merged.head
        if (v.prior !in Rules.QUALIFYING) return Judged(v, emptyList(), null)
        if (v.contradictions > 0) return Judged(v, emptyList(), null)
        // Only pages that were assessed for THIS idea and found to support it may be shown to the judge or cited.
        val supporting = v.refs.filter { it.stance == Stance.SUPPORTS }.mapNotNull { it.sourceId }.toSet()
        val docs = v.pages.filter { it.sourceId in supporting && it.sourceId !in quarantined }
        val draft = attempt(Guard.Kind.REASONER, "feasibility") { env.reasoner.assessFeasibility(g, c, docs) }
            ?: return Judged(v, emptyList(), null)
        val facts = (g.confirmedFacts + g.inferredConstraints).associateBy { it.ref }
        val proven = draft.evidence.mapNotNull { cite ->
            val src = cite.sourceId?.let { registry.get(it) }
            val fact = cite.contextRef?.let { facts[it] }
            when {
                src != null && src.sourceId in supporting && src.sourceId !in quarantined && src.basis == Basis.PAGE_READ && Text.contains(src.text, cite.quote) ->
                    EvidenceRef(src.sourceId, null, src.url, src.retrievedAtMs, Stance.SUPPORTS, cite.quote.trim(), "QUOTE_FOUND_IN_PAGE_READ")
                fact != null && cite.quote.isNotBlank() && Text.norm(fact.text).contains(Text.norm(cite.quote)) ->
                    EvidenceRef(null, fact.ref, "memory:${fact.ref}", env.clock(), Stance.SUPPORTS, cite.quote.trim(), "OWNER_FACT")
                else -> { trace.note("feasibility", "citation rejected: not in the retrieval log or quote not found (${cite.sourceId ?: cite.contextRef})"); null }
            }
        }
        return Judged(v, proven, draft.preMortem)
    }

    // ---- G + H: selection and ranking ----

internal suspend fun InsightEngine.Run.select(g: GoalModel, judged: List<Judged>): InsightOutcome {
        val contextKey = (g.confirmedFacts + g.inferredConstraints).map { it.ref }.sorted().joinToString(",")
        val qualified = ArrayList<Pair<Judged, Double>>()
        val passing = ArrayList<Judged>()
        judged.forEach { j ->
            val c = j.verified.merged.head
            val why = Rules.disqualification(env.config, j)
            if (why != null) rejected.add(Rejection(c.id, c.raw.title, why.first, why.second)) else passing.add(j)
        }
        if (passing.isNotEmpty()) trace.note("feedback", "start")
        passing.forEach { j ->
            val c = j.verified.merged.head
            val w = try { env.feedback.weight(Text.norm(c.raw.title), contextKey) } catch (e: CancellationException) { throw e } catch (_: Exception) { 0.0 }
            val base = j.proven.size.coerceAtMost(3) * 0.5 + (if (j.verified.prior == PriorArt.CROSS_DOMAIN_TRANSFER) 0.25 else 0.0)
            qualified.add(j to base + 2.0 * w.coerceIn(-1.0, 1.0))
        }
        val ranked = qualified.sortedByDescending { it.second }.map { it.first }
        val top = ranked.take(3)
        ranked.drop(3).forEach { j ->
            val c = j.verified.merged.head
            rejected.add(Rejection(c.id, c.raw.title, "RANKED_BELOW_TOP_3", "qualified, but not among the three selected"))
        }
        val items = top.map { Rules.toItem(it) }
        val status = when {
            items.size >= 3 -> Status.COMPLETE
            items.isNotEmpty() -> Status.PARTIAL
            else -> Status.NONE
        }
        if (status == Status.PARTIAL) limits.add("Only ${items.size} idea(s) qualified; the list was not padded.")
        if (status == Status.NONE) limits.add("No idea passed every check.")
        return outcome(status, false, items)
    }
