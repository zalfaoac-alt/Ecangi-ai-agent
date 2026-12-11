package org.ecangi.agent.iaaa.composio

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ComposioGateTest {
    private fun meta(tags: String, instant: String) = JSONObject("""{"tags":$tags,"instant":$instant}""")

    @Test fun onlyAnnotatedNoPriceNonfinancialReadsAreFree() {
        assertEquals(ComposioGate.Tier.READ_ONLY,
            ComposioGate.tier(meta("""["readOnlyHint"]""", """{"supported":false}"""), setOf("documents")))
        assertEquals(ComposioGate.Tier.CONFIRM,
            ComposioGate.tier(meta("""["readOnlyHint","destructiveHint"]""", """{"supported":false}"""), setOf("documents")))
        assertEquals(ComposioGate.Tier.CONFIRM,
            ComposioGate.tier(meta("[]", """{"supported":false}"""), setOf("documents")))
    }

    @Test fun financialPricedAndUnknownCostWritesAlwaysEscalate() {
        assertEquals(ComposioGate.Tier.STRICT,
            ComposioGate.tier(meta("""["readOnlyHint"]""", """{"supported":false}"""), setOf("payment-processing")))
        assertEquals(ComposioGate.Tier.STRICT,
            ComposioGate.tier(meta("""["readOnlyHint"]""", """{"supported":true,"price":{"description":"estimate"}}"""), setOf("documents")))
        assertEquals(ComposioGate.Tier.STRICT,
            ComposioGate.tier(meta("""["createHint"]""", "null"), setOf("documents")))
        assertFalse(ComposioGate.Tier.STRICT.canRemember)
    }

    @Test fun voiceConfirmationAcceptsOnlyTheOwnersExactArabicYes() {
        assertTrue(ComposioGate.voiceYes(" نعم "))
        assertFalse(ComposioGate.voiceYes("لا، ليس نعم"))
        assertFalse(ComposioGate.voiceYes("«نعم»"))
        assertFalse(ComposioGate.voiceYes(null))
    }

    @Test fun multipleAccountsNeverDefaultOrAcceptAnUnknownId() {
        val accounts = listOf("coup_first", "coup_second")
        assertNull(ComposioGate.chooseAccount(accounts, null))
        assertNull(ComposioGate.chooseAccount(accounts, "coup_third"))
        assertEquals("coup_second", ComposioGate.chooseAccount(accounts, "coup_second"))
        assertEquals("coup_first", ComposioGate.chooseAccount(accounts.take(1), null))
    }
}
