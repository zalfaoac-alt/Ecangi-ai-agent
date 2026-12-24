package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.R
import org.ecangi.agent.iaaa.provider.BackupModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupProviderSectionTest {
    @Test fun draftRetainsConfigurationWithoutDisplayingSavedKey() {
        val model = checkNotNull(BackupModel.of("Example", "https://mock.example/v1", "m", "1", "2"))
            .copy(stream = true, contextLimit = 2048)
        val draft = BackupProviderDraft(model, R.string.independence_not_tested)
        assertEquals(model.name, draft.name)
        assertEquals(model.baseUrl, draft.url)
        assertEquals(model.model, draft.model)
        assertEquals("2048", draft.contextLimit)
        assertTrue(draft.stream)
        assertEquals("", draft.key)
        assertEquals("", draft.draftAddress)
        assertEquals(R.string.independence_not_tested, draft.status)
    }
}
