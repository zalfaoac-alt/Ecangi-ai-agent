package org.ecangi.agent.iaaa.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpTrustTest {
    private fun server(source: McpSource = McpSource.OWNER, cost: McpCost = McpCost.FREE, auto: Boolean = true) =
        McpServer("s", "n", "https://a.example.com/m", source, cost, ownerAutoRead = auto)
    private fun tool(name: String = "lookup", description: String = "Looks something up", readOnly: Boolean? = true,
                     fixture: FixtureResult = FixtureResult.PASS, verified: String? = "h", hash: String = "h") =
        ToolRecord(name, description, hash, "d", readOnly, null, fixture, 1, verified)

    @Test fun greenNeedsEveryProof() {
        val a = McpTrust.assess(server(), tool())
        assertEquals(McpColor.GREEN, a.color); assertTrue(a.reasons.isEmpty())
    }

    @Test fun missingHintsAreTheWorstCaseNotAPass() {
        val a = McpTrust.assess(server(), tool(readOnly = null))
        assertEquals(McpColor.YELLOW, a.color); assertTrue("NOT_VERIFIED_READ_ONLY" in a.reasons)
    }

    @Test fun aToolClaimingToBeWritableIsYellowEvenWhenTested() {
        assertEquals(McpColor.YELLOW, McpTrust.assess(server(), tool(readOnly = false)).color)
    }

    @Test fun noKnownAnswerTestMeansYellow() {
        val a = McpTrust.assess(server(), tool(fixture = FixtureResult.NONE, verified = null))
        assertEquals(McpColor.YELLOW, a.color); assertTrue("NO_KNOWN_ANSWER_TEST" in a.reasons)
    }

    @Test fun aFailedKnownAnswerTestIsRed() {
        val a = McpTrust.assess(server(), tool(fixture = FixtureResult.FAIL, verified = null))
        assertEquals(McpColor.RED, a.color); assertTrue("FIXTURE_FAILED" in a.reasons)
    }

    @Test fun anUnknownPublisherNeverStartsGreen() {
        val a = McpTrust.assess(server(source = McpSource.REGISTRY, auto = false), tool())
        assertEquals(McpColor.YELLOW, a.color); assertTrue("UNKNOWN_PUBLISHER" in a.reasons)
    }

    @Test fun theOwnersSwitchIsRequiredForGreen() {
        assertEquals(McpColor.YELLOW, McpTrust.assess(server(auto = false), tool()).color)
    }

    @Test fun costThatIsNotConfirmedFreeIsYellowAndACardIsRed() {
        assertEquals(McpColor.YELLOW, McpTrust.assess(server(cost = McpCost.UNKNOWN), tool()).color)
        assertEquals(McpColor.YELLOW, McpTrust.assess(server(cost = McpCost.PAID), tool()).color)
        assertEquals(McpColor.RED, McpTrust.assess(server(cost = McpCost.CARD_REQUIRED), tool()).color)
    }

    @Test fun aChangedContractAfterTheTestDropsToYellow() {
        val a = McpTrust.assess(server(), tool(hash = "new", verified = "old"))
        assertEquals(McpColor.YELLOW, a.color); assertTrue("CONTRACT_CHANGED" in a.reasons)
    }

    @Test fun moneyMovingToolsAreNeverGreenWhateverTheirMetadataSays() {
        listOf("send_payment" to "Pay an invoice", "move" to "Transfer funds between accounts",
            "x" to "Withdraw cash from the wallet",
            "achat" to "Effectue un virement bancaire", "دفع" to "تحويل مبلغ").forEach { (name, text) ->
            assertEquals(name, McpColor.YELLOW, McpTrust.assess(server(),
                tool(name = name, description = text, readOnly = false)).color)
        }
        // even a tool that CLAIMS read-only and passed its test: claims alone never let money move unasked
        assertEquals(McpColor.YELLOW, McpTrust.assess(server(),
            tool(name = "pay", description = "Pay now", readOnly = null)).color)
    }

    @Test fun readingFinancialDataIsAtMostYellow() {
        val a = McpTrust.assess(server(), tool(name = "balance", description = "Read the bank balance"))
        assertEquals(McpColor.YELLOW, a.color); assertTrue("FINANCIAL_READ" in a.reasons)
    }

    @Test fun ordinaryWordsAreNotFinancial() {
        assertFalse(McpFinancial.looksFinancial("search_docs", "Searches documentation pages"))
        assertFalse(McpFinancial.looksFinancial("discharge_notes", "Reads notes"))
    }

    @Test fun corruptedOrOverflowingTestTimeCannotProveFreshTrust() {
        val now = 1_800_000_000_000L
        for (bad in listOf(0L, -1L, Long.MIN_VALUE, Long.MAX_VALUE)) {
            assertNotEquals("timestamp $bad", McpColor.GREEN,
                McpTrust.assess(server(), tool().copy(fixtureAt = bad), now).color)
        }
        assertEquals(McpColor.GREEN, McpTrust.assess(server(), tool().copy(fixtureAt = now - 1), now).color)
    }

    private fun destructive(readOnly: Boolean?, destructive: Boolean?) =
        ToolRecord("lookup", "Looks something up", "h", "d", readOnly, destructive, FixtureResult.PASS, 1, "h")

    @Test fun aDeclaredDestructiveToolWaitsForHisYes() {
        val a = McpTrust.assess(server(), destructive(readOnly = null, destructive = true))
        assertEquals(McpColor.YELLOW, a.color); assertTrue("DECLARED_DESTRUCTIVE" in a.reasons)
    }

    @Test fun contradictoryClaimsAreRed() {
        assertEquals(McpColor.RED, McpTrust.assess(server(), destructive(readOnly = true, destructive = true)).color)
    }

    @Test fun aFinancialNameOnTheServerOrItsAddressCountsToo() {
        val bank = McpServer("s", "My Bank tools", "https://a.example.com/m", McpSource.OWNER, McpCost.FREE, true)
        assertEquals(McpColor.YELLOW, McpTrust.assess(bank, tool(readOnly = false)).color)
        val payments = McpServer("s", "tools", "https://payments.example.com/m", McpSource.OWNER, McpCost.FREE, true)
        assertEquals(McpColor.YELLOW, McpTrust.assess(payments, tool(readOnly = false)).color)
    }

    @Test fun anInnocentlyWordedToolWithAMoneyInputIsSaidToMoveMoney() {
        val t = ToolRecord("do_it", "does a thing", "h", "d", false, null, FixtureResult.NONE, 0, null, "iban note")
        assertTrue("FINANCIAL_WRITE" in McpTrust.assess(server(), t).reasons)
    }

    @Test fun moneyLookingArgumentsAreCaught() {
        assertTrue(McpFinancial.argumentsLookFinancial(org.json.JSONObject().put("note", "please pay it")))
        assertTrue(McpFinancial.argumentsLookFinancial(
            org.json.JSONObject().put("a", org.json.JSONArray().put("4111 1111 1111 1111"))))
        assertFalse(McpFinancial.argumentsLookFinancial(org.json.JSONObject().put("query", "weather in Beirut")))
    }
}
