package org.ecangi.agent.iaaa.mcp

import org.ecangi.agent.cleanv2.speaking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

class McpCardFactsTest {
    private val original = McpCardFacts.lookup
    @After fun restore() { McpCardFacts.lookup = original }

    @Test fun anUnknownServerIsSaidToBeUnknown() {
        McpCardFacts.lookup = { _, _ -> null }
        assertTrue(speaking("en") { McpCardFacts.lines("zz", "t") }.contains("zz is not in Eagle's list"))
        assertTrue(speaking("ar") { McpCardFacts.lines("zz", "t") }.contains("zz ليس في قائمة إيجل"))
    }

    private fun card() = McpCardFacts.lines("s", "lookup")

    /** What he must know to decide, and nothing that only the program compares (the fingerprint of the tool). */
    @Test fun theCardNamesAddressOriginReasonCostAndClaimInHisLanguage() {
        McpCardFacts.lookup = { _, _ -> McpCardFacts.Facts("Docs", "https://x.example/mcp", McpCardFacts.origin(
            McpSource.REGISTRY),
            McpCardFacts.verdict(listOf("NO_KNOWN_ANSWER_TEST"), McpCost.PAID), McpCardFacts.claims(null)) }
        val shown = speaking("ar") { card() }
        listOf("Docs", "https://x.example/mcp", "lookup", "السجل العام", "اختبار جوابه معروف", "قد تكلّفك مالاً",
            "لا يقول الخادم").forEach { assertTrue(it, shown.contains(it)) }
        assertTrue(speaking("fr") { card() }.contains("registre public"))
    }

    /** A reason that McpTrust gives and this card does not know would be said only in general. */
    @Test fun everyReasonOfTheTrustRuleHasItsOwnWords() {
        val source = java.io.File("src/main/java/org/ecangi/agent/iaaa/mcp/McpTrust.kt").readText()
        val reasons = Regex("(?:yellow \\+=.*?|else )\"([A-Z_]+)\"").findAll(source).map { it.groupValues[1] }.toSet()
        assertTrue(reasons.size >= 10)
        val said = reasons.map { speaking("en") { McpCardFacts.why(it) } }
        assertTrue(said.toString(), said.toSet().size == reasons.size &&
            said.none { it == speaking("en") { McpCardFacts.why("?") } })
    }

    @Test fun theApprovalOfAServerToolShowsNoCode() {
        McpCardFacts.lookup = { _, _ -> null }
        val args = org.json.JSONObject().put("server", "s").put("tool", "t").put("contract", "f00dfeed")
            .put("arguments", org.json.JSONObject().put("query", "ثلج").put("count", 2))
        val asked = speaking("ar") { org.ecangi.agent.cleanv2.SessionToolApproval.describe(
            org.ecangi.agent.iaaa.NativeToolCall("1", "mcp_act", args.toString()), args) }
        assertTrue(asked.preview, "عبارة البحث: ثلج" in asked.preview && "العدد: 2" in asked.preview)
        assertTrue(asked.preview, "{" !in asked.preview && "f00dfeed" !in asked.preview && "contract" !in asked.preview)
        val broken = org.json.JSONObject(args.toString()).put("arguments", "x")
        assertTrue(speaking("ar") { org.ecangi.agent.cleanv2.SessionToolApproval.describe(
            org.ecangi.agent.iaaa.NativeToolCall("1", "mcp_act", broken.toString()), broken) }.preview.contains(
                "لن يُرسل شيء"))
    }
}
