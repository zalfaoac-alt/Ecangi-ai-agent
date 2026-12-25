package org.ecangi.agent.iaaa.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicProviderRegistryTest {
    private class Records : DynamicProviderRegistry.Records {
        var data = ""
        var fail = false
        override fun read() = data
        override fun write(value: String) { check(!fail); data = value }
    }

    private fun model(name: String, endpoint: String = "https://novel.example/v1", id: String = "new-model",
                      input: String = "1", output: String = "2") =
        checkNotNull(BackupModel.of(name, endpoint, id, input, output))

    @Test fun unreadableEncryptedRegistryCannotCrashTheSettingsEnableAdmission() {
        val registry = DynamicProviderRegistry(object : DynamicProviderRegistry.Records {
            override fun read(): String = error("encrypted storage unavailable")
            override fun write(value: String) = error("must not reset")
        })
        assertFalse(registry.hasEligibleForSettings())
        assertTrue(runCatching { registry.list() }.isFailure)
    }

    @Test fun arbitraryNamesAndIndependentCredentialsSurviveReopening() {
        val records = Records()
        val registry = DynamicProviderRegistry(records)
        val a = registry.add(model("Unknown vendor One"), "test-key-one", paid = true)
        val b = registry.add(model("Unknown vendor Two"), "test-key-two", paid = true)
        val reopened = DynamicProviderRegistry(records)
        assertEquals(setOf(a.id, b.id), reopened.list().map { it.id }.toSet())
        assertEquals("test-key-one", reopened.get(a.id)?.credential)
        assertEquals("test-key-two", reopened.get(b.id)?.credential)
        assertFalse(reopened.get(a.id)!!.eligible)
        assertFalse(reopened.get(a.id).toString().contains("test-key-one"))
    }

    @Test fun editedOriginCannotReuseCredentialOrApproval() {
        val registry = DynamicProviderRegistry(Records())
        val draft = registry.add(model("Arbitrary"), "key-one", paid = true)
        val active = registry.qualify(draft, ModelExam.Result.PASSED, share = true)!!
        assertTrue(active.eligible)
        assertNull(registry.edit(active.id, model("Moved", "https://another.example/v1"), "", paid = true))
        assertTrue(registry.current(active))
        val changed = registry.edit(active.id, model("Moved", "https://another.example/v1"), "key-two", paid = true)!!
        assertFalse(changed.eligible)
        assertFalse(registry.current(active))
        assertEquals("key-two", changed.credential)
    }

    @Test fun disablingAndReenablingNeverRevivesInFlightSnapshot() {
        val registry = DynamicProviderRegistry(Records())
        val ready = registry.qualify(registry.add(model("Arbitrary"), "key", paid = true),
            ModelExam.Result.PASSED, share = true)!!
        assertTrue(registry.current(ready))
        registry.setEnabled(ready.id, false)
        assertFalse(registry.current(ready))
        registry.setEnabled(ready.id, true)
        assertFalse(registry.current(ready))
        assertFalse(registry.get(ready.id)!!.eligible)
        assertNull(registry.qualify(ready, ModelExam.Result.PASSED, true))
    }

    @Test fun zeroPricesAreNotProofExceptVerifiedWireContract() {
        val registry = DynamicProviderRegistry(Records())
        val unknown = registry.add(model("Free claimed", input = "0", output = "0"), "key", paid = false)
        assertEquals(DynamicProviderRegistry.Billing.UNKNOWN, unknown.billing)
        assertFalse(unknown.canExamine)
        assertNull(registry.qualify(unknown, ModelExam.Result.PASSED, true))
        val free = registry.add(model("Any display name", "https://openrouter.ai/api/v1", "vendor/model:free", "0",
            "0"), "key", paid = false)
        assertEquals(DynamicProviderRegistry.Billing.FREE, free.billing)
        assertTrue(free.canExamine)
        val paid = registry.add(model("Paid but not authorized"), "key", paid = false)
        assertEquals(DynamicProviderRegistry.Billing.PAID, paid.billing)
        assertFalse(paid.canExamine)
    }
    
    @Test fun failedCommitAndDeleteRespectCurrentAuthority() {
        val records = Records()
        val registry = DynamicProviderRegistry(records)
        val p = registry.qualify(registry.add(model("Arbitrary"), "key", paid = true), ModelExam.Result.PASSED, true)!!
        records.fail = true
        assertTrue(runCatching { registry.remove(p.id) }.isFailure)
        assertTrue(registry.current(p))
        records.fail = false
        registry.remove(p.id)
        assertFalse(registry.current(p))
        assertNull(registry.get(p.id))
    }

    @Test fun invalidKeyAndUnsuccessfulExamNeverEnable() {
        val registry = DynamicProviderRegistry(Records())
        assertTrue(runCatching { registry.add(model("Vendor"), "bad\nkey", paid = true) }.isFailure)
        val draft = registry.add(model("Vendor"), "good-key", paid = true)
        assertNull(registry.qualify(draft, ModelExam.Result.BAD_KEY, true))
        assertFalse(registry.get(draft.id)!!.eligible)
    }
}
