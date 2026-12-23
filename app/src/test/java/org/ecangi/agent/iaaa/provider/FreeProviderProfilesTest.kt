package org.ecangi.agent.iaaa.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeProviderProfilesTest {
    private class Records : FreeProviderProfiles.Records {
        val values = mutableMapOf<FreeProviderSlot, String>()
        var fail = false
        override fun read(slot: FreeProviderSlot) = values[slot].orEmpty()
        override fun write(slot: FreeProviderSlot, record: String) {
            check(!fail)
            values[slot] = record
        }
        override fun remove(slot: FreeProviderSlot) { values.remove(slot) }
    }
    private fun accepted(slot: FreeProviderSlot, account: String = "", model: String = slot.defaultModel,
                         key: String = "dummy-credential"): FreeProviderProfile =
        checkNotNull(FreeProviderProfile.draft(slot, account, model, key, confirmedFreePlan = true))
            .examined(ModelExam.Result.PASSED)

    @Test fun freeSlotRequiresOwnerAttestationAndKnownExactEndpoint() {
        assertNull(FreeProviderProfile.draft(FreeProviderSlot.GROQ, "", "m", "key", false))
        assertNull(FreeProviderProfile.draft(FreeProviderSlot.CLOUDFLARE, "../accounts/other", "m", "key", true))
        assertNull(FreeProviderProfile.draft(FreeProviderSlot.CLOUDFLARE, "a".repeat(32), "non-cf", "key", true))
        assertEquals("https://api.cloudflare.com/client/v4/accounts/" + "a".repeat(32) + "/ai/v1",
            accepted(FreeProviderSlot.CLOUDFLARE, "a".repeat(32)).model.baseUrl)
    }
    @Test fun routerRequiresPinnedFreeVariantNotPaidOrRandomRouter() {
        assertNull(FreeProviderProfile.draft(FreeProviderSlot.OPEN_ROUTER, "", "openrouter/free", "k", true))
        assertNull(FreeProviderProfile.draft(FreeProviderSlot.OPEN_ROUTER, "", "x/y", "k", true))
        assertTrue(accepted(FreeProviderSlot.OPEN_ROUTER, model = "x/y:free").eligible)
    }
    @Test fun noAutomaticEligibilityUntilExamAndFullPrivateConsent() {
        val draft = checkNotNull(FreeProviderProfile.draft(FreeProviderSlot.GROQ, "", "m", "k", true))
        assertFalse(draft.eligible)
        val tested = draft.examined(ModelExam.Result.PASSED)
        assertTrue(tested.eligible)
        assertFalse(tested.examined(ModelExam.Result.WRONG_ANSWER).eligible)
    }
    @Test fun atomicRecordUpdatePreservesPriorCredentialOnFailure() {
        val r = Records(); val store = FreeProviderProfiles(r)
        val old = accepted(FreeProviderSlot.GROQ, key = "old")
        store.save(old); r.fail = true
        assertTrue(runCatching { store.save(accepted(FreeProviderSlot.GROQ, key = "new")) }.isFailure)
        assertTrue(store.current(old))
    }
    @Test fun separateProfilesNeverShareCredentialsAndRevocationInvalidatesOldSnapshot() {
        val store = FreeProviderProfiles(Records())
        val a = accepted(FreeProviderSlot.GROQ)
        val b = accepted(FreeProviderSlot.OPEN_ROUTER, model = "x/y:free")
        store.save(a); store.save(b)
        assertTrue(store.current(a)); assertTrue(store.current(b))
        store.remove(a.slot)
        assertFalse(store.current(a)); assertTrue(store.current(b))
    }
    @Test fun tamperedRecordCannotSendKeyToDifferentHost() {
        val r = Records(); val store = FreeProviderProfiles(r)
        val a = accepted(FreeProviderSlot.GROQ)
        store.save(a)
        r.values[a.slot] = r.values.getValue(a.slot).replace("api.groq.com", "untrusted.example")
        assertNull(store.read(a.slot))
    }
    @Test fun previouslyQualifiedButUnverifiableDirectPlansCannotRoutePrivateContext() {
        for (slot in listOf(FreeProviderSlot.GROQ, FreeProviderSlot.CLOUDFLARE)) {
            val a = accepted(slot, account = "a".repeat(32)).withPrivateConsent(true)
            assertTrue(a.eligible)
            assertFalse("A local free-plan checkbox cannot prevent paid overage: $slot", a.eligibleForPrivateContext)
        }
        assertTrue(accepted(FreeProviderSlot.OPEN_ROUTER, model = "x/y:free")
            .withPrivateConsent(true).eligibleForPrivateContext)
    }

    @Test fun geminiFreeNeverEligibleForPrivateContext() {
        val g = accepted(FreeProviderSlot.GEMINI, model = "gemini-free-test")
        assertFalse(g.eligibleForPrivateContext)
    }
}
