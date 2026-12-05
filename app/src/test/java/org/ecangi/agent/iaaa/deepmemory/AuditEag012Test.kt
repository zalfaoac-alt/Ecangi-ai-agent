package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Auditor probe, EAG-012: an unknown or missing status is provisional; only the legacy local array is confirmed. */
class AuditEag012Test {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun anUnknownStatusIsNotEvidenceOfConfirmation() {
        val f = File(tmp.root, "v2.json").apply {
            writeText("""{"version":2,"facts":[{"id":"a","text":"fixture","kind":"FACT","created":1,"updated":1,"status":"SOMETHING_NEW"}]}""")
        }
        assertEquals(FactStore.Status.PROVISIONAL, FactStore(f).all().single().status)
    }

    @Test fun aStatuslessVersionTwoRecordIsNotConfirmed() {
        val f = File(tmp.root, "v2b.json").apply {
            writeText("""{"version":2,"facts":[{"id":"b","text":"fixture","kind":"FACT","created":1,"updated":1}]}""")
        }
        assertEquals(FactStore.Status.PROVISIONAL, FactStore(f).all().single().status)
    }

    @Test fun theLegacyLocalArrayStaysConfirmed() {
        val f = File(tmp.root, "legacy.json").apply {
            writeText("""[{"id":"c","text":"fixture","kind":"FACT","created":1,"updated":1}]""")
        }
        assertEquals(FactStore.Status.CONFIRMED, FactStore(f).all().single().status)
    }
}
