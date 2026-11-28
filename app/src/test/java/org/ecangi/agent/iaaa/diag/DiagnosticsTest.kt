package org.ecangi.agent.iaaa.diag

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Phase 5A faults 4, 11, 15, 23, 27, 30: crash records, damaged store, storage size, isolation. */
class DiagnosticsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aCrashBecomesASanitizedIncidentGroupedByCause() {
        val e = IllegalStateException("token=sk-abcdefghijklmnopqrstuvwx failed").apply {
            stackTrace = arrayOf(StackTraceElement("org.ecangi.agent.iaaa.execution.TaskRunner", "advance", "TaskRunner.kt", 42)) }
        val i = Diagnostics.crashIncident("main", e)
        assertEquals("crash", i.component); assertFalse((i.observed + i.evidence).contains("sk-abc"))
        assertTrue(i.evidence.contains("at TaskRunner.advance:42")); assertEquals(Incident.Cause.PROBABLE, i.cause)
        assertEquals(i.fingerprint, Diagnostics.crashIncident("other-thread", IllegalStateException("other text").apply { stackTrace = e.stackTrace }).fingerprint)
        assertEquals(Incident.Cause.INSUFFICIENT_EVIDENCE, Diagnostics.crashIncident("main", RuntimeException().apply { stackTrace = emptyArray() }).cause)
    }

    /** Without the phone key (as in this JVM) an unreadable file is left untouched and reported as Damaged, never wiped;
     *  on the phone SecureJson sets broken bytes aside and starts afresh. Either way the caller fences it (HealthDialog, check()). */
    @Test fun anUnreadableIncidentsFileIsNeverWiped() {
        val f = File(tmp.root, "incidents.json").apply { writeText("{not json") }
        assertThrows(org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged::class.java) { IncidentStore(f).all() }
        assertEquals("{not json", f.readText())
    }

    @Test fun largeStoresAreReportedBySizeOnly() {
        val i = Resources.largeStores(listOf("memory.json" to Resources.STORE_WARN_BYTES + 1, "small.json" to 10))
        assertEquals(1, i.size); assertEquals("storage", i[0].component); assertTrue(i[0].evidence.contains("file=memory.json"))
    }
}
