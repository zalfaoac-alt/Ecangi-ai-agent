package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Independent audit probes for the remediation head 033b4a1. Written by the auditor, not the implementer. */
class AuditRemediationTest {
    @get:Rule val tmp = TemporaryFolder()

    /** EAG-011: a failed owner correction must not change what this session shows. */
    @Test fun eag011_failedConfirmationLeavesTheSessionViewUnchanged() {
        val k = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        try {
            DeviceKey.override = { k }
            val s = FactStore(File(tmp.root, "facts.json"))
            val before = s.upsertSlot("residence", "Fixture city A", FactStore.Kind.PROFILE, now = 1)!!
            val candidate = s.upsertSlot("residence", "Fixture city B", FactStore.Kind.PROFILE, now = 2)!!
            DeviceKey.override = { null }
            assertFalse(s.confirm(candidate.id, now = 3))
            assertEquals("Fixture city A", s.all(includeTrashed = true).firstOrNull { it.id == before.id }?.text)
        } finally { DeviceKey.override = null }
    }

    /** EAG-012: an unrecognised stored state must never read as confirmed. */
    @Test fun eag012_unknownStoredStateIsProvisional() {
        val f = File(tmp.root, "unknown.json").apply {
            writeText("""{"version":2,"facts":[{"id":"a","text":"fixture fact","kind":"PROFILE","created":1,"updated":1,"status":"WEIRD_FUTURE_STATE"}]}""")
        }
        val fact = FactStore(f).all().single()
        assertEquals(FactStore.Status.PROVISIONAL, fact.status)
    }

    /** EAG-012: a statusless v2 record is not evidence of confirmation. */
    @Test fun eag012_statuslessV2RecordIsNotConfirmed() {
        val f = File(tmp.root, "nostatus.json").apply {
            writeText("""{"version":2,"facts":[{"id":"b","text":"fixture fact two","kind":"PROFILE","created":1,"updated":1}]}""")
        }
        assertFalse(FactStore(f).all().single().status == FactStore.Status.CONFIRMED)
    }

    /** EAG-023 (regression check): an Arabic time correction to a direct alarm order should still work. */
    @Test fun eag023_arabicAlarmCorrectionStillWorks() {
        val allowed = org.ecangi.agent.iaaa.phone.PhoneIntents.ownerAsked("set_alarm",
            org.ecangi.agent.iaaa.phone.PhoneIntents.Owner("خليها 7:30", "نبهني الساعة 7"))
        assertTrue(allowed)
    }
}
