package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.composio.ComposioGate.Tier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposioMoneyTest {
    private fun tool(slug: String, tags: String, vararg fields: String) = JSONObject().put("slug", slug)
        .put("tags", org.json.JSONArray(tags)).put("instant", JSONObject().put("supported", false))
        .put("input_parameters", JSONObject().put("type", "object").put("properties", JSONObject().apply {
            fields.forEach { put(it, JSONObject().put("type", "string")) }
        }))

    private fun tier(tool: JSONObject, category: String?) = ComposioGate.effectiveTier("app", tool.getString("slug"),
        ComposioGate.tier(tool, setOfNotNull(category)))

    @Test fun aPaymentHiddenBehindAnInnocentNameAndCategoryIsRefusedByWhatItAsksFor() {
        for (field in listOf("card_number", "iban", "paymentMethodId", "bank_account", "wallet_address"))
            assertEquals(field, Tier.HUMAN_ONLY, tier(tool("TRAVEL_FINISH", """["createHint"]""", field), "travel"))
        val nested = JSONObject("""{"slug":"TRAVEL_FINISH","tags":["createHint"],"input_parameters":{"properties":
            {"booking":{"type":"object","properties":{"payment":{"properties":{"card_token":{}}}}}}}}""")
        assertEquals(Tier.HUMAN_ONLY, tier(nested, "travel"))
        assertEquals(Tier.HUMAN_ONLY, tier(tool("X_CHECK", """["readOnlyHint"]""", "iban"), null))
    }

    @Test fun aPaymentWronglyTaggedAsAReadIsRefused() {
        assertEquals(Tier.HUMAN_ONLY, tier(tool("TRAVEL_PAY_BOOKING", """["readOnlyHint"]"""), "travel"))
        assertEquals(Tier.HUMAN_ONLY, tier(tool("FOOD_PLACE_ORDER", """["readOnlyHint"]"""), "food"))
        assertEquals(Tier.HUMAN_ONLY, tier(tool("APP_TRANSFER_FUNDS", """["updateHint"]"""), "productivity"))
    }

    @Test fun pricesAskEveryTimeAndOrdinaryToolsKeepTheirTier() {
        assertEquals(Tier.STRICT, tier(tool("CRM_NEW_DEAL", """["createHint"]""", "amount", "currency"), "crm"))
        assertEquals(Tier.CONFIRM, tier(tool("NOTION_CREATE_PAGE", """["createHint"]""", "title"), "documents"))
        assertEquals(Tier.READ_ONLY, tier(tool("SHOP_LIST_ORDERS", """["readOnlyHint"]""", "page"), "documents"))
        assertEquals(Tier.CONFIRM,
            tier(tool("TRELLO_CARD_CREATE", """["createHint"]""", "card_id"), "productivity"))
        assertEquals(Tier.READ_ONLY, tier(tool("APP_PAYMENT_STATUS", """["readOnlyHint"]""", "id"), "documents"))
        assertTrue(ComposioMoney.moves("SHOP_BULK_CREATE_ORDERS", taggedRead = false))
        assertFalse(ComposioMoney.moves("DRIVE_TRANSFER_OWNERSHIP", taggedRead = false))
        assertTrue(ComposioMoney.acts("STRIPE_CREATE_X"))
    }

    /** The catalog's word "read" is not believed when the name of the tool says that it does something. */
    @Test fun aToolThatActsNeverRunsUnaskedBecauseItIsCalledARead() {
        for (slug in listOf("WISE_CREATE_TRANSFER", "STRIPE_CREATE_SUBSCRIPTION", "X_BOOK_FLIGHT", "X_TRANSFER_CREATE",
            "X_SUBSCRIBE_PLAN", "X_RENT_NUMBER", "X_VOID_INVOICE"))
            assertEquals(slug, Tier.STRICT, tier(tool(slug, """["readOnlyHint"]"""), "productivity"))
        for (slug in listOf("COINBASE_TRADE_ASSET", "X_TIP_CREATOR", "X_TOPUP_BALANCE"))
            assertEquals(slug, Tier.HUMAN_ONLY, tier(tool(slug, """["readOnlyHint"]"""), "productivity"))
        for (slug in listOf("LIBRARY_GET_BOOK", "CRM_LIST_DEALS"))
            assertEquals(slug, Tier.READ_ONLY, tier(tool(slug, """["readOnlyHint"]"""), "productivity"))
    }
}
