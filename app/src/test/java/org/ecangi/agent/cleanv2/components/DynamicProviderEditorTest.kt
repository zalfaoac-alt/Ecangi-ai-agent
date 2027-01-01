package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.provider.get

import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class DynamicProviderEditorTest {
    @Test fun changingOriginDoesNotReuseSavedCredentialOrConsent() {
        val registry = DynamicProviderRegistry(object : DynamicProviderRegistry.Records {
            var data = ""
            override fun read() = data
            override fun write(value: String) { data = value }
        })
        val model = checkNotNull(BackupModel.of("Test", "https://mock.example/v1", "m", "1", "1"))
        val saved = registry.add(model, "fixture-key", true)
        val draft = DynamicEditorDraft(saved)
        assertEquals("fixture-key", draft.credential(saved))
        draft.url = "https://other.example/v1"
        draft.changedConfiguration()
        assertFalse(draft.paid)
        assertFalse(draft.share)
        assertEquals("", draft.credential(saved))
        assertNull(draft.saveDraft(registry, saved))
        assertEquals(saved.revision, registry.get(saved.id)?.revision)
    }
}
