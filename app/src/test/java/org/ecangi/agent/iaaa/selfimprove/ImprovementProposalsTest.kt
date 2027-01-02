package org.ecangi.agent.iaaa.selfimprove

import org.ecangi.agent.iaaa.selfimprove.FailureLog.Event
import org.ecangi.agent.iaaa.selfimprove.FailureLog.Kind
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ImprovementProposalsTest {
    private val now = 100L * 24 * 60 * 60 * 1000
    private fun ev(kind: Kind, key: String, ex: String, daysAgo: Int = 1) =
        Event(now - daysAgo * 24L * 60 * 60 * 1000, kind, key, ex)

    @Test fun repeatedFailuresBecomeProposalsWithRealExamples() {
        val events = List(3) { ev(Kind.TOOL_FAILURE, "read_web_page:www.iea.org", "solar question $it") } +
            List(2) { ev(Kind.PROVIDER_ERROR, "HTTP 429", "q") }
        val proposals = ImprovementProposals.from(events, now, metricFixedAt = 0)
        assertEquals(1, proposals.size)
        val p = proposals.single()
        assertEquals("TOOL_FAILURE:read_web_page:www.iea.org", p.id)
        assertEquals(3, p.count)
        assertEquals(listOf("solar question 0", "solar question 1", "solar question 2"), p.evidence)
        assertFalse(p.touchesSafety)
    }

    @Test fun screenTapProposalAsksForPhoneEvidenceAndNeverSuggestsBlindRetry() {
        val proposals = ImprovementProposals.from(
            List(3) { ev(Kind.TOOL_FAILURE, "screen_tap", "screen_changed — open settings") } +
                List(3) { ev(Kind.TOOL_FAILURE, "read_web_page", "an unrelated web question") }, now
        ).associateBy { it.id }
        val tap = proposals.getValue("TOOL_FAILURE:screen_tap")
        assertEquals(3, tap.evidence.size)
        assertTrue(tap.suggestion.contains("safety refusal"))
        assertTrue(tap.suggestion.contains("never automatically repeat"))
        assertFalse(tap.suggestion.contains("skipping that source"))
        assertTrue(proposals.getValue("TOOL_FAILURE:read_web_page").suggestion.contains("skipping that source"))
    }

    @Test fun oldEventsDoNotCount() {
        val events = List(3) { ev(Kind.LOW_VERIFICATION, "research", "q", daysAgo = 20) }
        assertTrue(ImprovementProposals.from(events, now, metricFixedAt = 0).isEmpty())
    }

    @Test fun workOrderCarriesProblemExamplesAndRules() {
        val p = ImprovementProposals.from(List(4) { ev(Kind.LOW_VERIFICATION, "research", "Lebanon GDP $it") }, now,
            metricFixedAt = 0).single()
        val order = ImprovementProposals.workOrder(p, approvedAt = 0)
        assertTrue(order.startsWith(
            "EAGLE improvement proposal (written by the agent, approved by the owner on 1970-01-01)"))
        assertTrue(order.contains("- Lebanon GDP 3"))
        assertTrue(order.contains("promotion only with the owner's approval"))
    }

    @Test fun rejectedProposalsAreHiddenAndDecisionsPersist() {
        val file = File(createTempDir(), "decisions.json")
        val proposals = ImprovementProposals.from(
            List(3) { ev(Kind.PROVIDER_ERROR, "HTTP 503", "q") } + List(3) {
            ev(Kind.LOW_VERIFICATION, "research", "q") }, now, metricFixedAt = 0)
        ImprovementProposals.Decisions(file).set("PROVIDER_ERROR:HTTP 503", Status.REJECTED)
        ImprovementProposals.Decisions(file).set("LOW_VERIFICATION:research", Status.LATER)
        val visible = ImprovementProposals.Decisions(file).visible(proposals)
        assertEquals(listOf("LOW_VERIFICATION:research" to Status.LATER), visible.map { it.first.id to it.second })
    }

    @Test fun weakSourceEventsLoggedBeforeTheMetricFixNeverMakeAProposal() {
        val fixedAt = now - 5L * 24 * 60 * 60 * 1000
        val old = List(3) { ev(Kind.LOW_VERIFICATION, "research", "كم الساعة الآن؟", daysAgo = 9) }
        val fresh = List(3) { ev(Kind.LOW_VERIFICATION, "research", "real research $it", daysAgo = 1) }
        assertTrue(ImprovementProposals.from(old, now, metricFixedAt = fixedAt).isEmpty())
        assertEquals(1, ImprovementProposals.from(old + fresh, now, metricFixedAt = fixedAt).size)
        assertEquals(listOf("real research 0", "real research 1", "real research 2"),
            ImprovementProposals.from(old + fresh, now, metricFixedAt = fixedAt).single().evidence)
    }
}
