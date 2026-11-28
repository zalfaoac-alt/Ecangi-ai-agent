package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.diag.Incident.Severity
import org.ecangi.agent.iaaa.diag.Incident.Status
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Phase 5A faults 12, 14, 15, 24, 29: dedup, different causes, reopen, cap, survives reopen/upgrade. */
class IncidentStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private var clock = 1_000L
    private fun store() = IncidentStore(File(tmp.root, "i.json")) { clock }
    private fun inc(rule: String, sev: Severity = Severity.P2, component: String = "execution", code: String = "") =
        Incident(Incident.fingerprint(component, rule, code = code), component, rule, sev, "t $rule")

    @Test fun theSameCauseIsOneIncidentWithACount() {
        store().record(inc("a"), "b1"); clock += 10; val i = store().record(inc("a"), "b2")
        assertEquals(1, store().all().size); assertEquals(2, i.count); assertEquals(listOf("b1", "b2"), i.builds)
        assertEquals(1_000L, i.firstSeen); assertEquals(1_010L, i.lastSeen)
    }

    @Test fun aSimilarSymptomWithAnotherCauseIsSeparate() {
        store().record(inc("a", code = "x"), "b1"); store().record(inc("a", code = "y"), "b1")
        assertEquals(2, store().all().size)
    }

    @Test fun aHigherSeverityIsNeverHidden() {
        store().record(inc("a", Severity.P3), "b1"); val i = store().record(inc("a", Severity.P0), "b1")
        assertEquals(Severity.P0, i.severity)
        assertEquals(Severity.P0, store().record(inc("a", Severity.P4), "b1").severity)
    }

    @Test fun aNewBuildAloneNeverResolves_aPassingRuleOnANewerBuildDoes_andAReturnReopens() {
        val s = store(); s.record(inc("a"), "b1")
        s.recheck(setOf("other"), emptySet(), "b2")
        assertEquals(Status.VERIFICATION_PENDING, s.all()[0].status)              // newer build, rule not re-run: pending
        s.recheck(setOf("a"), setOf(inc("a").fingerprint), "b2"); assertTrue(s.all()[0].open)   // still failing
        s.recheck(setOf("a"), emptySet(), "b2"); assertEquals(Status.VERIFIED_RESOLVED, s.all()[0].status)
        assertEquals(Status.REOPENED, s.record(inc("a"), "b3").status)
    }

    @Test fun aCrashResolvesOnlyAfterAQuietWeekOnANewerBuild() {
        val s = store(); s.record(inc("uncaught", Severity.P1, "crash"), "b1")
        clock += IncidentStore.QUIET_FOR_RESOLVE - 1; s.recheck(emptySet(), emptySet(), "b2"); assertTrue(s.all()[0].open)
        clock += 1; s.recheck(emptySet(), emptySet(), "b2"); assertFalse(s.all()[0].open)
        s.record(inc("uncaught", Severity.P1, "crash"), "b2")
        clock += IncidentStore.QUIET_FOR_RESOLVE * 2; s.recheck(emptySet(), emptySet(), "b2"); assertTrue(s.all()[0].open)  // same build: never
    }

    @Test fun theStoreIsCappedClosedFirst() {
        val s = store()
        repeat(IncidentStore.MAX + 5) { s.record(inc("r$it", if (it < 3) Severity.P0 else Severity.P4), "b1") }
        val all = s.all(); assertEquals(IncidentStore.MAX, all.size)
        assertEquals(3, all.count { it.severity == Severity.P0 })                   // the cap never drops a P0 first
    }
}
