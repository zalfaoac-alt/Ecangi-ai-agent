package org.ecangi.agent.iaaa.creative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightParsingTest {
    @Test fun aJsonArrayInsideProseIsRead() {
        assertEquals(listOf("a", "b"), InsightParsing.stringList("إليك: [\"a\", \"b\"] شكرًا"))
        assertEquals(emptyList<String>(), InsightParsing.stringList("لا JSON هنا"))
    }

    @Test fun candidatesKeepUnknownProbabilityDistinctFromInvalid() {
        val r = InsightParsing.candidates("""[{"title":"A","mechanism":"m","probability":0.05},{"title":"B","mechanism":"m"},{"title":"C","mechanism":"m","probability":"oops"}]""")
        assertEquals(0.05, r[0].probability!!, 1e-9)
        assertNull(r[1].probability)
        assertTrue(r[2].probability!!.isNaN())
        assertEquals(emptyList<RawCandidate>(), InsightParsing.candidates("[ broken"))
    }

    @Test fun intentNeedsAKnownRoute() {
        assertEquals(Route.DIRECT, InsightParsing.intent("""{"route":"direct"}""")!!.route)
        assertEquals(Depth.DEEP, InsightParsing.intent("""x {"route":"analytic","depth":"deep"} y""")!!.depth)
        assertNull(InsightParsing.intent("""{"route":"maybe"}"""))
        assertNull(InsightParsing.intent(null))
    }

    @Test fun groupsKeepOnlyRealGroups() {
        assertEquals(listOf(listOf(0, 2)), InsightParsing.groups("""{"groups":[[0,2],[1]]}"""))
        assertNull(InsightParsing.groups("nothing"))
    }

    @Test fun anUnreadableVerdictIsNullNotAGuess() {
        assertNull(InsightParsing.verdict("yes"))
        val v = InsightParsing.verdict("""{"same_mechanism":true,"stance":"contradicts","quote":"q","source_has_directives":true}""")!!
        assertEquals(Stance.CONTRADICTS, v.stance)
        assertTrue(v.sourceHasDirectives && v.sameMechanism && !v.sameDomain)
    }

    @Test fun feasibilityDropsEvidenceWithoutAQuote() {
        val f = InsightParsing.feasibility("""{"evidence":[{"source_id":"S1","quote":"a real passage"},{"source_id":"S2","quote":""}],
            "pre_mortem":{"failure_cause":"c","first_reversible_step":"s","missing_evidence":"m"}}""")!!
        assertEquals(1, f.evidence.size)
        assertEquals("S1", f.evidence[0].sourceId)
        assertEquals("c", f.preMortem.failureCause)
    }

    @Test fun searchOutputParsing() {
        val ok = InsightParsing.searchHits("""{"results":[{"title":"T","url":"https://a.example","snippet":"s"},{"title":"no url"}]}""")!!
        assertEquals(listOf(SearchHit("https://a.example", "T", "s")), ok)
        assertNull(InsightParsing.searchHits("""{"ok":false,"error":"x"}"""))
        assertNull(InsightParsing.searchHits("not json"))
        assertTrue(InsightParsing.searchHits("""{"results":[]}""")!!.isEmpty())
    }

    @Test fun onlyASuccessfulReadWithTextIsAPage() {
        val p = InsightParsing.pageText("""{"success":true,"url":"https://a.example","text":"body","retrievedAt":100}""", "u", 5L)!!
        assertEquals(100_000L, p.retrievedAtMs)
        assertNull(InsightParsing.pageText("""{"success":false,"text":"body"}""", "u", 5L))
        assertNull(InsightParsing.pageText("""{"success":true,"text":" "}""", "u", 5L))
        assertNotNull(InsightParsing.pageText("""{"success":true,"text":"x"}""", "u", 5L))
    }
}
