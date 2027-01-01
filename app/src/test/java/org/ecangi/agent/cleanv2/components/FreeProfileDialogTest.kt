package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.provider.FreeProviderProfile
import org.ecangi.agent.iaaa.provider.FreeProviderSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FreeProfileDialogTest {
    @Test fun existingProfileDoesNotPopulateCredentialOrFreePlanConfirmation() {
        val slot = FreeProviderSlot.OPEN_ROUTER
        val profile = checkNotNull(FreeProviderProfile.draft(slot, "", "vendor/model:free", "fixture-key", true))
        val draft = FreeProfileDialog(slot, profile)
        assertEquals("vendor/model:free", draft.model)
        assertEquals("", draft.key)
        assertFalse(draft.confirmedFree)
        assertFalse(draft.privateConsent)
    }
}
