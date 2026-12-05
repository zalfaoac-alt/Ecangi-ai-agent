package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Independent audit of EAG-011 (commit 8eaff2e). Written by the auditor, not by the implementer. */
class AuditEag011Test {
    @get:Rule val tmp = TemporaryFolder()
    private fun key() = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    /** A failed owner confirmation must not change what this session shows, not only what the disk holds. */
    @Test fun aFailedConfirmationLeavesTheSessionViewUnchanged() {
        val k = key()
        val file = File(tmp.root, "facts.json")
        try {
            DeviceKey.override = { k }
            val s = FactStore(file)
            val before = s.upsertSlot("residence", "Fixture city A", FactStore.Kind.PROFILE, now = 1)!!
            val candidate = s.upsertSlot("residence", "Fixture city B", FactStore.Kind.PROFILE, now = 2)!!
            DeviceKey.override = { null }
            assertFalse(s.confirm(candidate.id, now = 3))
            // Same session, no restart: the owner's fact must still read as before.
            assertEquals("Fixture city A", s.all().first { it.id == before.id }.text)
        } finally {
            DeviceKey.override = null
        }
    }
}
