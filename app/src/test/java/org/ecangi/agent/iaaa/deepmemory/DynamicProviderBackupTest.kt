package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.provider.get

import org.ecangi.agent.iaaa.provider.current

import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.ModelExam
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicProviderBackupTest {
    private class Records : DynamicProviderRegistry.Records {
        private var data = ""
        override fun read() = data
        override fun write(value: String) { data = value }
    }
    private fun registry() = DynamicProviderRegistry(Records())
    private fun model(name: String = "New provider") =
        BackupModel.of(name, "https://new.example.invalid/v1", "other-model", "1", "2")!!

    @Test fun forgedPermissionsAndCredentialsAreNotRestorable() {
        val src = registry()
        val profile = src.qualify(src.add(model(), "secret-test-123", true), ModelExam.Result.PASSED, true)!!
        val exported = DynamicProviderBackup.export(src)
        assertFalse(exported.toString().contains("secret-test-123"))
        val forged = exported.getJSONObject(0)
        forged.put("enabled", true).put("paid", true).put("key", "forged-key")
        forged.put("model", profile.model.toJson())
        val validated = DynamicProviderBackup.parse(JSONObject().put(DynamicProviderBackup.FIELD, exported))
        val dest = registry()
        assertEquals(1, DynamicProviderBackup.restore(dest, validated))
        val restored = dest.get(profile.id)!!
        assertEquals(model(), restored.model)
        assertFalse(restored.enabled)
        assertFalse(restored.paid)
        assertFalse(restored.eligible)
        assertEquals("", restored.credential)
    }

    @Test fun localProfileAndGrantSurviveRepeatRestoration() {
        val src = registry()
        val old = src.add(model(), "source-only-key", true)
        val rows = DynamicProviderBackup.export(src)
        val dest = registry()
        DynamicProviderBackup.restore(dest, rows)
        val configured = dest.edit(old.id, model("Local profile"), "destination-only-key", true)!!
        val reenabled = dest.setEnabled(configured.id, true)!!
        val paid = dest.edit(reenabled.id, reenabled.model, "", true)!!
        val qualified = dest.qualify(paid, ModelExam.Result.PASSED, true)!!
        val baseline = DynamicProviderBackup.baseline(dest)
        assertEquals(0, DynamicProviderBackup.restore(dest, rows))
        assertEquals(DynamicProviderBackup.Result(0, 1, 0), DynamicProviderBackup.verify(dest, rows, baseline))
        assertTrue(dest.current(qualified))
        assertTrue(dest.get(old.id)!!.eligible)
        assertEquals("destination-only-key", dest.get(old.id)!!.credential)
    }

    @Test fun malformedDuplicateOrSecretBearingMetadataIsRefused() {
        val src = registry()
        val p = src.add(model(), "independent-test-key", false)
        val rows = DynamicProviderBackup.export(src)
        val duplicate = JSONArray(rows.toString()).put(rows.getJSONObject(0))
        assertTrue(runCatching { DynamicProviderBackup.parse(JSONObject().put(DynamicProviderBackup.FIELD, duplicate)) }
            .isFailure)
        val unsafe = JSONArray(rows.toString())
        unsafe.getJSONObject(0).put("model", p.model.copy(name = "api key: another-credential").toJson())
        assertTrue(runCatching { DynamicProviderBackup.parse(JSONObject().put(DynamicProviderBackup.FIELD, unsafe)) }
            .isFailure)
    }

    @Test fun verificationFindsLossOrChangedLocalConfiguration() {
        val src = registry()
        val p = src.add(model(), "new-test-key", true)
        val rows = DynamicProviderBackup.export(src)
        val dest = registry()
        assertEquals(1, DynamicProviderBackup.verify(dest, rows, JSONObject()).missing)
        DynamicProviderBackup.restore(dest, rows)
        val baseline = DynamicProviderBackup.baseline(dest)
        dest.edit(p.id, model("Changed"), "local-test-key", true)
        assertEquals(1, DynamicProviderBackup.verify(dest, rows, baseline).missing)
    }

    @Test fun legacyConfigurationUsesStableInertIdentityAndCannotOverwriteLocalRegistry() {
        val old = model("Original legacy")
        val first = DynamicProviderBackup.legacyRow("backup_model", old, "legacy-dummy-key")!!
        val newer = DynamicProviderBackup.legacyRow("backup_model", old.copy(name = "Changed legacy"), "another-key")!!
        assertEquals(first.getString("id"), newer.getString("id"))
        val dst = registry()
        DynamicProviderBackup.restore(dst, JSONArray().put(first))
        val id = first.getString("id")
        val changed = dst.edit(id, old.copy(name = "Local preferred"), "device-dummy-key", true)!!
        val exported = DynamicProviderBackup.export(dst, JSONArray().put(newer))
        assertEquals(1, exported.length())
        assertEquals("Local preferred", DynamicProviderRegistry.parseSettings(exported).single().model.name)
        assertTrue(dst.current(changed))
        assertNull(DynamicProviderBackup.legacyRow("backup_model", old.copy(name = "legacy-dummy-key"),
            "legacy-dummy-key"))
    }

    @Test fun verificationAlsoProtectsUnrelatedLocalRegistryEntries() {
        val src = registry()
        src.add(model(), "source-test-key", true)
        val rows = DynamicProviderBackup.export(src)
        val dest = registry()
        val unrelated = dest.add(model("Local only"), "local-test-key", false)
        val before = DynamicProviderBackup.baseline(dest)
        DynamicProviderBackup.restore(dest, rows)
        assertEquals(0, DynamicProviderBackup.verify(dest, rows, before).missing)
        dest.remove(unrelated.id)
        assertEquals(1, DynamicProviderBackup.verify(dest, rows, before).missing)
    }
}
