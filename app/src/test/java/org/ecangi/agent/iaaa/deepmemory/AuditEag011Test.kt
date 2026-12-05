package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Auditor probe, EAG-011: a failed confirmation must not change what the session shows. */
class AuditEag011Test {
    @get:Rule val tmp = TemporaryFolder()
    private fun key() = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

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
            assertEquals("Fixture city A", s.all(includeTrashed = true).firstOrNull { it.id == before.id }?.text)
        } finally {
            DeviceKey.override = null
        }
    }

    @Test fun aFailedConfirmationIsNotSeenAfterAWriteThatSucceeds() {
        val k = key()
        val file = File(tmp.root, "facts.json")
        try {
            DeviceKey.override = { k }
            val s = FactStore(file)
            val before = s.upsertSlot("residence", "Fixture city A", FactStore.Kind.PROFILE, now = 1)!!
            val candidate = s.upsertSlot("residence", "Fixture city B", FactStore.Kind.PROFILE, now = 2)!!
            DeviceKey.override = { null }
            assertFalse(s.confirm(candidate.id, now = 3))
            DeviceKey.override = { k }
            s.add("Fixture unrelated fact", FactStore.Kind.FACT, now = 4)
            assertEquals("Fixture city A", FactStore(file).all(includeTrashed = true).first { it.id == before.id }.text)
            assertEquals("Fixture city A", s.all(includeTrashed = true).first { it.id == before.id }.text)
        } finally {
            DeviceKey.override = null
        }
    }
}
