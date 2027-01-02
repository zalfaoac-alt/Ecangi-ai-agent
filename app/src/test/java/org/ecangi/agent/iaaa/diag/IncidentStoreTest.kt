package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.diag.Incident.Severity
import org.ecangi.agent.iaaa.diag.Incident.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Phase 5A faults 12, 14, 15, 24, 29: dedup, different causes, reopen, cap, survives reopen/upgrade. */
class IncidentStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private var clock = 1_000L
    /** R7.3: builds of the approved line, each containing the ones before it. */
    private val L = BuildLineage(BuildLineage.APPROVED_REFS.first(), setOf("aaaaaaa", "bbbbbbb", "ccccccc"))
    private fun store() = IncidentStore(File(tmp.root, "i.json")) { clock }
    private fun inc(rule: String, sev: Severity = Severity.P2, component: String = "execution", code: String = "") =
        Incident(Incident.fingerprint(component, rule, code = code), component, rule, sev, "t $rule")

    @Test fun theSameCauseIsOneIncidentWithACount() {
        store().record(inc("a"), "v@aaaaaaa#1"); clock += 10; val i = store().record(inc("a"), "v@bbbbbbb#2")
        assertEquals(1, store().all().size); assertEquals(2, i.count);
            assertEquals(listOf("v@aaaaaaa#1", "v@bbbbbbb#2"), i.builds)
        assertEquals(1_000L, i.firstSeen); assertEquals(1_010L, i.lastSeen)
    }

    @Test fun aSimilarSymptomWithAnotherCauseIsSeparate() {
        store().record(inc("a", code = "x"), "v@aaaaaaa#1"); store().record(inc("a", code = "y"), "v@aaaaaaa#1")
        assertEquals(2, store().all().size)
    }

    @Test fun aHigherSeverityIsNeverHidden() {
        store().record(inc("a", Severity.P3), "v@aaaaaaa#1");
            val i = store().record(inc("a", Severity.P0), "v@aaaaaaa#1")
        assertEquals(Severity.P0, i.severity)
        assertEquals(Severity.P0, store().record(inc("a", Severity.P4), "v@aaaaaaa#1").severity)
    }

    @Test fun aNewBuildAloneNeverResolves_aPassingRuleOnANewerBuildDoes_andAReturnReopens() {
        val s = store(); s.record(inc("a"), "v@aaaaaaa#1")
        s.recheck(setOf("other"), emptySet(), "v@bbbbbbb#2", lineage = L)
        // newer build, rule not re-run: pending
        assertEquals(Status.VERIFICATION_PENDING, s.all()[0].status)
        // still failing
        s.recheck(setOf("a"), setOf(inc("a").fingerprint), "v@bbbbbbb#2", lineage = L); assertTrue(s.all()[0].open)
        s.recheck(setOf("a"), emptySet(), "v@bbbbbbb#2", lineage = L);
            assertEquals(Status.VERIFIED_RESOLVED, s.all()[0].status)
        assertEquals(Status.REOPENED, s.record(inc("a"), "v@ccccccc#3").status)
    }

    @Test fun aCrashResolvesOnlyAfterAQuietWeekOnANewerBuild() {
        val s = store(); s.record(inc("uncaught", Severity.P1, "crash"), "v@aaaaaaa#1")
        clock += IncidentStore.QUIET_FOR_RESOLVE - 1; s.recheck(emptySet(), emptySet(), "v@bbbbbbb#2", lineage = L);
            assertTrue(s.all()[0].open)
        clock += 1; s.recheck(emptySet(), emptySet(), "v@bbbbbbb#2", lineage = L); assertFalse(s.all()[0].open)
        s.record(inc("uncaught", Severity.P1, "crash"), "v@bbbbbbb#2")
        // same build: never
        clock += IncidentStore.QUIET_FOR_RESOLVE * 2; s.recheck(emptySet(), emptySet(), "v@bbbbbbb#2", lineage = L);
            assertTrue(s.all()[0].open)
    }

    @Test fun theStoreIsCappedClosedFirst() {
        val s = store()
        repeat(IncidentStore.MAX + 5) { s.record(inc("r$it", if (it < 3) Severity.P0 else Severity.P4), "v@aaaaaaa#1") }
        val all = s.all(); assertEquals(IncidentStore.MAX, all.size)
        assertEquals(3, all.count { it.severity == Severity.P0 })                   // the cap never drops a P0 first
    }

    /** DIA-13, 14, 15: each step with its time and version survives, and a return is told as a return. */
    @Test fun theHistoryOfAnIncidentIsKeptAcrossVersions() {
        store().record(inc("a"), "v@aaaaaaa#1"); clock += 10
        store().recheck(emptySet(), emptySet(), "v@bbbbbbb#2", lineage = L); clock += 10
        store().recheck(setOf("a"), emptySet(), "v@bbbbbbb#2", lineage = L); clock += 10
        store().recheck(setOf("a"), emptySet(), "v@bbbbbbb#2", lineage = L); clock += 10
        store().record(inc("a"), "v@ccccccc#3")
        val kept = store().all().single()
        assertEquals(listOf(Status.DETECTED to 1_000L, Status.VERIFICATION_PENDING to 1_010L,
            Status.VERIFIED_RESOLVED to 1_020L,
            Status.REOPENED to 1_040L), kept.history.map { it.status to it.at })
        assertEquals("v@bbbbbbb#2", kept.history[2].build)
        assertEquals(1, kept.returns)
        val report = HealthReport.markdown(listOf(kept), HealthReport.Overall.ATTENTION, "v@ccccccc#3", 1L, true)
        assertTrue(report, "REGRESSION: it came back 1×" in report && "VERIFIED_RESOLVED" in report)
    }

    @Test fun aLongHistoryIsBoundedAndKeepsTheNewest() {
        var i = inc("a")
        repeat(50) { i = i.moved(if (it % 2 == 0) Status.VERIFIED_RESOLVED else Status.REOPENED, it.toLong(), "b") }
        assertEquals(Incident.MOST_STEPS, i.history.size); assertEquals(49L, i.history.last().at)
    }

    /** A measurement proves the end of a state outside the code without an update; it never closes a fault in the
     * code. */
    @Test fun aMeasuredStateEndsOnTheSameVersion_aCodeFaultDoesNot() {
        val s = store(); s.record(inc("room"), "v@aaaaaaa#1"); s.record(inc("code"), "v@aaaaaaa#1")
        s.recheck(setOf("code"), emptySet(), "v@aaaaaaa#1", lineage = L, proven = setOf(inc("room").fingerprint))
        assertEquals(mapOf("room" to false, "code" to true), s.all().associate { it.rule to it.open })
        s.record(inc("room"), "v@aaaaaaa#1")
        s.recheck(emptySet(), setOf(inc("room").fingerprint), "v@aaaaaaa#1", lineage = L,
            proven = setOf(inc("room").fingerprint))
        assertTrue("still found is never proven gone", s.all().single { it.rule == "room" }.open)
    }
}
