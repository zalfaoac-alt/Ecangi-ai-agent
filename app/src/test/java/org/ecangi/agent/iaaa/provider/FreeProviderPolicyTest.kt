package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeProviderPolicyTest {
    private val prefs = FakePreferences()
    private val policy get() = FreeProviderPolicy(prefs) { "paid-identity" }

    @Test fun hisPaidProviderComesFirstUntilHeChoosesOtherwise() {
        assertEquals(ProviderMode.AUTO, policy.mode)
        assertTrue(policy.freeUsable)
        for (mode in ProviderMode.choices) {
            policy.choose(mode)
            assertEquals("kept after a restart", mode, policy.mode)
            assertEquals(mode != ProviderMode.PAID_ONLY, policy.freeUsable)
        }
    }

    @Test fun anEarlierSwitchDoesNotDefeatHisDecision() {
        prefs.edit().putBoolean("free_first", true).commit()
        assertEquals("the switch of before", ProviderMode.AUTO, policy.mode)
        policy.enable(true)
        assertEquals(ProviderMode.FREE_FIRST, policy.mode)
        policy.choose(ProviderMode.AUTO)
        assertEquals(ProviderMode.AUTO, policy.mode)
        assertFalse(policy.enabled)
    }

    @Test fun onlyARealChangeEndsTheWorkOfTheOldChoice() {
        val before = policy.generation
        policy.choose(ProviderMode.AUTO)
        assertEquals(before, policy.generation)
        policy.choose(ProviderMode.PAID_ONLY)
        assertEquals(before + 1, policy.generation)
    }

    @Test fun anUnknownStoredChoiceIsNoChoice() {
        prefs.edit().putString("provider_mode", "SOMETHING").commit()
        assertEquals("A corrupted explicit choice cannot silently reopen paid access", ProviderMode.FREE_ONLY,
            policy.mode)
        prefs.edit().remove("provider_mode").commit()
        assertEquals("Absent choice retains the owner's default", ProviderMode.AUTO, policy.mode)
    }
}
