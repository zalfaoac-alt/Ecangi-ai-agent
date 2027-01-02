package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.diag.HealthReport.Overall
import org.ecangi.agent.iaaa.diag.Incident.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 5A: never "healthy" on stale or partial checks; exports are sanitized and point at files. */
class HealthReportTest {
    private val now = 10L * HealthReport.STALE_MS
    private fun inc(sev: Severity, status: Incident.Status = Incident.Status.DETECTED) =
        Incident("fp$sev$status", "execution", "r", sev, "title", "exp", "obs sk-abcdefghijklmnopqrstuvwxyz",
        listOf("key=AIzaSy1234567890abcdefghij"), status = status)

    @Test fun overallState() {
        assertEquals(Overall.HEALTHY, HealthReport.overall(emptyList(), now - 1000, now, true))
        assertEquals(Overall.UNKNOWN, HealthReport.overall(emptyList(), null, now, true))
        assertEquals(Overall.UNKNOWN, HealthReport.overall(emptyList(), now - HealthReport.STALE_MS - 1, now, true))
        assertEquals(Overall.UNKNOWN, HealthReport.overall(emptyList(), now - 1000, now, exitCoverage = false))
        assertEquals("a check from the future proves nothing", Overall.UNKNOWN,
            HealthReport.overall(emptyList(), now + 1, now, true))
        assertEquals("a known fault is said all the same", Overall.CRITICAL,
            HealthReport.overall(listOf(inc(Severity.P0)), now + 1, now, true))
        assertEquals(Overall.ATTENTION, HealthReport.overall(listOf(inc(Severity.P2)), now - 1000, now, true))
        assertEquals(Overall.HEALTHY, HealthReport.overall(listOf(inc(Severity.P3)), now - 1000, now, true))
        assertEquals(Overall.CRITICAL, HealthReport.overall(listOf(inc(Severity.P0)), now - 1000, now, true))
        assertEquals(Overall.HEALTHY, HealthReport.overall(listOf(inc(Severity.P0, Incident.Status.VERIFIED_RESOLVED)),
            now - 1000, now, true))
    }

    @Test fun exportsAreSanitizedAndPointAtFiles() {
        val md = HealthReport.markdown(listOf(inc(Severity.P1)), Overall.ATTENTION, "v@abc", now, true,
            "memory (PSS): 1 KB (MEASURED)")
        val js = HealthReport.json(listOf(inc(Severity.P1)), Overall.ATTENTION, "v@abc", now)
        listOf(md, js).forEach { assertFalse(it.contains("sk-abcdef")); assertFalse(it.contains("AIzaSy12")) }
        assertTrue(md.contains("look first at: iaaa/execution/TaskRunner.kt")); assertTrue(md.contains("Not covered"))
        assertTrue(md.contains("memory (PSS)")); assertTrue(js.contains("\"severity\": \"P1\""))
    }

    @Test fun jsonExportRedactsEveryTextBoundaryEvenIfItsCallerDidNotSanitize() {
        val token = "ghp_SYNTHETIC_DIAGNOSTIC_abcdefghijkl"
        val label = "client_secret=SYNTHETIC_DIAGNOSTIC_VALUE"
        val i = inc(Severity.P1).copy(fingerprint = token, component = label, rule = token,
            builds = listOf("v@123456789abc#20", label), history =
                listOf(Incident.Step(Incident.Status.DETECTED, now, label)))
        val out = HealthReport.json(listOf(i), Overall.ATTENTION, label, now)
        assertFalse(out, token in out || "SYNTHETIC_DIAGNOSTIC_VALUE" in out)
        assertTrue(out, "v@123456789abc#20" in out)
    }

    private val currentBuild = "v@123456789abc#20"
    private val priorBuild = "v@abcdef123456#19"

    private fun buildCases(): List<Incident> = listOf(
        inc(Severity.P1).copy(fingerprint = "current", title = "Current-only incident", builds = listOf(currentBuild)),
        inc(Severity.P0).copy(fingerprint = "prior", title = "Prior-only incident", builds = listOf(priorBuild)),
        inc(Severity.P2).copy(fingerprint = "recurring", title = "Recurring incident",
        builds = listOf(priorBuild, currentBuild)),
        inc(Severity.P3).copy(fingerprint = "unknown", title = "Unattributed incident", builds = emptyList()),
        inc(Severity.P0, Incident.Status.VERIFIED_RESOLVED).copy(fingerprint = "resolved", title = "Resolved incident",
        builds = listOf(priorBuild))
    )

    @Test fun markdownSeparatesOpenIncidentsByRecordedBuildWithoutResolvingHistory() {
        val cases = buildCases()
        val overall = HealthReport.overall(cases, now, now, true)
        assertEquals(Overall.CRITICAL, overall)
        val md = HealthReport.markdown(cases, overall, currentBuild, now, true)
        val current = "### Current build (2)"
        val prior = "### Prior builds (1)"
        val unknown = "### Unknown build (1)"
        assertTrue(md.contains(current))
        assertTrue(md.contains(prior))
        assertTrue(md.contains(unknown))
        val currentSection = md.substringAfter(current).substringBefore(prior)
        val priorSection = md.substringAfter(prior).substringBefore(unknown)
        val unknownSection = md.substringAfter(unknown)
        assertTrue(currentSection.contains("Current-only incident"))
        assertTrue(currentSection.contains("Recurring incident"))
        assertFalse(currentSection.contains("Prior-only incident"))
        assertTrue(priorSection.contains("Prior-only incident"))
        assertFalse(priorSection.contains("Recurring incident"))
        assertTrue(unknownSection.contains("Unattributed incident"))
        assertTrue(md.contains("Resolved and verified: 1"))
        assertEquals(4, cases.count { it.open })
    }

    @Test fun jsonPreservesAllIncidentsAndExplicitlyLabelsTheirBuildScope() {
        val cases = buildCases()
        val json = org.json.JSONObject(HealthReport.json(cases, Overall.CRITICAL, currentBuild, now))
        val rows = json.getJSONArray("incidents")
        assertEquals(cases.size, rows.length())
        val byId = (0 until rows.length()).associate { i ->
            rows.getJSONObject(i).let { it.getString("fingerprint") to it } }
        assertEquals("current", byId.getValue("current").getString("build_scope"))
        assertEquals("current", byId.getValue("recurring").getString("build_scope"))
        assertEquals("prior", byId.getValue("prior").getString("build_scope"))
        assertEquals("DETECTED", byId.getValue("prior").getString("status"))
        assertEquals("unknown", byId.getValue("unknown").getString("build_scope"))
        assertEquals("VERIFIED_RESOLVED", byId.getValue("resolved").getString("status"))
        val counts = json.getJSONObject("open_counts")
        assertEquals(2, counts.getInt("current"))
        assertEquals(1, counts.getInt("prior"))
        assertEquals(1, counts.getInt("unknown"))
    }

    @Test fun unknownBuildIdentifiersAreNeverInventedAsCurrentOrPrior() {
        val unknown = inc(Severity.P1).copy(builds = listOf("v@local#0"))
        assertEquals(HealthReport.BuildScope.UNKNOWN, HealthReport.scopeOf(unknown, "v@local#0"))
        assertEquals(HealthReport.BuildScope.UNKNOWN, HealthReport.scopeOf(unknown, currentBuild))
        assertEquals(HealthReport.BuildScope.UNKNOWN,
            HealthReport.scopeOf(unknown.copy(builds = listOf(priorBuild, "v@local#0")), currentBuild))
        assertEquals(HealthReport.BuildScope.CURRENT,
            HealthReport.scopeOf(unknown.copy(builds = listOf("v@local#0", currentBuild)), currentBuild))
    }

    @Test fun historicalAndroidExitDoesNotProveTheBuildInWhichItOccurred() {
        val exit = ExitHistory.Exit(6, 0, now - 1000, "", 100)
        val incident = ExitHistory.incident(exit, ExitHistory.meaning(exit.reason)).copy(builds = listOf(currentBuild))
        assertEquals(HealthReport.BuildScope.UNKNOWN, HealthReport.scopeOf(incident, currentBuild))
        assertEquals(HealthReport.BuildScope.UNKNOWN,
            HealthReport.scopeOf(incident.copy(builds = listOf(priorBuild)), currentBuild))
        assertTrue(incident.open)
        assertEquals(Overall.ATTENTION, HealthReport.overall(listOf(incident), now, now, true))
    }

    @Test fun dormantIncidentsLeaveTheVerdictButStayInTheHistoryAndComeBackOnRecurrence() {   // owner, Dec 11 2026
        val cases = buildCases().map { it.copy(lastSeen = now) }   // all seen today: only the build rule applies
        // Seen only on an older build: dormant for the verdict on the current build (the P0 "prior" one).
        assertTrue(HealthReport.dormant(cases.first { it.fingerprint == "prior" }, currentBuild, now))
        assertEquals(Overall.ATTENTION, HealthReport.overall(cases, now, now, true, currentBuild))
        // Without a build identity nothing is dormant (no proof of health).
        assertEquals(Overall.CRITICAL, HealthReport.overall(cases, now, now, true, null))
        // A recurrence on the current build makes it active again.
        val again = cases.map { if (it.fingerprint == "prior") it.copy(
            builds = listOf(priorBuild, currentBuild)) else it }
        assertEquals(Overall.CRITICAL, HealthReport.overall(again, now, now, true, currentBuild))
        // Not seen for more than 7 days on another build: dormant; still open, never resolved.
        val old = inc(Severity.P1).copy(builds = listOf(priorBuild), lastSeen = now - HealthReport.DORMANT_MS - 1)
        assertTrue(HealthReport.dormant(old, currentBuild, now) && old.open)
        val md = HealthReport.markdown(cases, Overall.ATTENTION, currentBuild, now, true)
        assertTrue(md, md.contains("Prior-only incident (dormant)"))
        assertTrue(md.contains("not counted in the overall verdict"))
    }

    @Test fun anIncidentQuietForSevenDaysIsDormantEvenOnTheCurrentBuild() {   // owner rule, GPT audit
        val quiet = inc(Severity.P1).copy(builds = listOf(currentBuild), lastSeen = now - HealthReport.DORMANT_MS - 1)
        assertTrue(HealthReport.dormant(quiet, currentBuild, now) && quiet.open)
        val recent = quiet.copy(lastSeen = now - 60_000)
        assertFalse(HealthReport.dormant(recent, currentBuild, now))
        assertTrue(HealthReport.json(listOf(quiet), Overall.HEALTHY, currentBuild, now).contains("\"dormant\": true"))
    }
}
