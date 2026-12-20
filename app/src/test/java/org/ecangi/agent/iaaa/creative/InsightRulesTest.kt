package org.ecangi.agent.iaaa.creative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class InsightRulesTest {
    private val config = InsightConfig()
    private val cand = Candidate("c1", "p", RawCandidate("T", "mech", "why", "step", "risk"))
    private fun doc(id: String, host: String, text: String = "A long enough passage about the mechanism here.") =
        Retrieved(id, "https://$host/x", host, "t", 0, Basis.PAGE_READ, text)
    private fun verdict(same: Boolean, domain: Boolean, quote: String = "passage about the mechanism") =
        EvidenceVerdict(same, domain, Stance.SUPPORTS, quote)

    private fun classify(searches: Int, vararg v: Pair<Retrieved, EvidenceVerdict>) =
        Rules.classify(config, Merged(cand, mutableListOf()), 2, searches, v.map { it.first }, v.toList())

    @Test fun threeSameDomainHostsMeanCommonAndOneMeansEstablished() {
        val three = classify(2, doc("S1", "a.example") to verdict(true, true), doc("S2", "b.example") to verdict(true, true), doc("S3", "c.example") to verdict(true, true))
        assertEquals(PriorArt.COMMON, three.prior)
        assertEquals(PriorArt.ESTABLISHED, classify(2, doc("S1", "a.example") to verdict(true, true)).prior)
    }

    @Test fun crossDomainMatchIsATransferNotAnAbsence() {
        assertEquals(PriorArt.CROSS_DOMAIN_TRANSFER, classify(2, doc("S1", "a.example") to verdict(true, false)).prior)
    }

    @Test fun absenceCountsOnlyWithEnoughSearchesAndPages() {
        val two = arrayOf(doc("S1", "a.example") to verdict(false, false), doc("S2", "b.example") to verdict(false, false))
        assertEquals(PriorArt.NOT_FOUND_IN_SEARCH_SCOPE, classify(2, *two).prior)
        assertEquals(PriorArt.INSUFFICIENT_SEARCH, classify(1, *two).prior)
        assertEquals(PriorArt.INSUFFICIENT_SEARCH, classify(2, doc("S1", "a.example") to verdict(false, false)).prior)
    }

    @Test fun aQuoteNotInThePageIsNeitherEvidenceNorACleanMiss() {
        val r = classify(2, doc("S1", "a.example") to verdict(true, true, "words that are not on the page at all"),
            doc("S2", "b.example") to verdict(false, false))
        assertEquals(PriorArt.INSUFFICIENT_SEARCH, r.prior)
        assertEquals(listOf("S2"), r.refs.map { it.sourceId })
    }

    @Test fun contradictionAndMissingPiecesDisqualify() {
        val v = Verified(Merged(cand, mutableListOf()), PriorArt.NOT_FOUND_IN_SEARCH_SCOPE, 2, 2, emptyList(), emptyList(), 1)
        assertEquals("CONTRADICTED_BY_EVIDENCE", Rules.disqualification(config, Judged(v, emptyList(), null))!!.first)
        val ok = Verified(Merged(cand, mutableListOf()), PriorArt.NOT_FOUND_IN_SEARCH_SCOPE, 2, 2, emptyList(), emptyList(), 0)
        assertEquals("FEASIBILITY_NOT_ASSESSED", Rules.disqualification(config, Judged(ok, emptyList(), null))!!.first)
        assertEquals("UNPROVEN_FEASIBILITY", Rules.disqualification(config, Judged(ok, emptyList(), PreMortem("f", "s", "m")))!!.first)
        val proof = EvidenceRef("S1", null, "https://a.example", 0, Stance.SUPPORTS, "q", "QUOTE_FOUND_IN_PAGE_READ")
        assertNull(Rules.disqualification(config, Judged(ok, listOf(proof), PreMortem("f", "s", "m"))))
        assertNotNull(Rules.disqualification(config, Judged(ok, listOf(proof), PreMortem("", "s", "m"))))
    }

    @Test fun interleavingNeverLetsOneProviderFillTheList() {
        fun m(id: String, p: String) = Merged(Candidate(id, p, RawCandidate(id, id, "", "", "")), mutableListOf())
        assertEquals(listOf("a1", "b1", "a2", "a3"), Rules.interleave(listOf(m("a1", "A"), m("a2", "A"), m("a3", "A"), m("b1", "B"))).map { it.head.id })
    }
}
