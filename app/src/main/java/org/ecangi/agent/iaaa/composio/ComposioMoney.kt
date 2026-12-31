package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject

/**
 * Signs that a tool moves money although its app's catalog category does not say so. Two independent ones: the tool's
 * own identifier, and what it asks to be given (a card, a bank account, a wallet). They only narrow: nothing here makes
 * a tool easier to run.
 */
internal object ComposioMoney {
    private val money = setOf("PAY", "PAYMENT", "PAYMENTS", "PAYOUT", "PAYOUTS", "CHARGE", "CHARGES", "REFUND",
        "REFUNDS", "CHECKOUT", "PURCHASE", "PURCHASES", "BUY", "SELL", "WITHDRAW", "WITHDRAWAL", "DEPOSIT", "DONATE",
        "FUNDS", "MONEY", "TRADE", "TOPUP", "TIP", "BID")
    private val actions = setOf("CREATE", "SEND", "PAY", "CHARGE", "CAPTURE", "CONFIRM", "EXECUTE", "TRANSFER",
        "REFUND", "UPDATE", "DELETE", "CANCEL", "PLACE", "SUBMIT", "BUY", "SELL", "WITHDRAW", "DEPOSIT", "APPROVE",
        "TRADE", "TOPUP", "TIP", "BID", "BOOK", "SUBSCRIBE", "RESERVE", "RENT", "ADD", "REMOVE", "SET", "MAKE",
        "START", "VOID")
    private val reads = setOf("LIST", "GET", "SEARCH", "FETCH", "FIND", "RETRIEVE")
    private val orders = setOf("PLACE", "CREATE", "SUBMIT", "EXECUTE", "CONFIRM")

    /** Input names, letters only, that hold a means of payment. */
    private val instruments = setOf("cardnumber", "cardtoken", "cvv", "cvc", "iban", "swiftcode",
        "accountnumber", "routingnumber", "bankaccount", "bankaccountid", "paymentmethod", "paymentmethodid",
        "paymentsource", "paymenttoken", "paymentintent", "walletaddress", "fromwallet",
        "towallet", "beneficiary", "beneficiaryid")
    private val prices = setOf("currency", "currencycode", "amount", "amountcents", "totalamount", "price",
        "unitamount")
    private const val MAX_DEPTH = 8

    private fun words(slug: String): Set<String> = slug.uppercase(java.util.Locale.ROOT).split('_', '-').toSet()

    /** In a money app these change something even when its catalog entry says "read". */
    fun acts(slug: String): Boolean = words(slug).any { it in actions }

    /** "List payments" only looks at them; "pay booking" does not, also when the catalog calls it a read. */
    fun moves(slug: String, taggedRead: Boolean): Boolean {
        val all = words(slug)
        val acts = all.any { it in actions }
        val order = ("ORDER" in all || "ORDERS" in all) && all.any { it in orders }
        val looks = !acts && (taggedRead || all.any { it in reads })
        return order || (all.any { it in money } && !looks)
    }

    /** null = nothing about money here. [read] = tagged a read; [moneyApp] = its app's category, null when unknown. */
    fun tier(tool: JSONObject, read: Boolean, moneyApp: Boolean?): ComposioGate.Tier? {
        val fields = fields(tool)
        val pays = fields.any { it in instruments }
        val changesMoneyApp = moneyApp == true && (!read || acts(tool.optString("slug")))
        return when {
            changesMoneyApp || (pays && (!read || moneyApp == null)) -> ComposioGate.Tier.HUMAN_ONLY
            pays || fields.count { it in prices } > 1 -> ComposioGate.Tier.STRICT
            // Called a read but its name does something, or it hands something over: he is asked each time.
            read && doesFirst(tool.optString("slug")) || "TRANSFER" in words(tool.optString("slug")) ->
                ComposioGate.Tier.STRICT
            else -> null
        }
    }

    /** "Create transfer" does something, "get transfer" looks: the first verb of the name decides. */
    private fun doesFirst(slug: String): Boolean = slug.uppercase(java.util.Locale.ROOT).split('_', '-')
        .firstOrNull { it in actions || it in reads } in actions

    private fun fields(tool: JSONObject): Set<String> = buildSet { collect(tool.opt("input_parameters"), this, 0) }

    /** Every declared input name, nested ones included; descriptions and examples are not read. */
    private fun collect(node: Any?, into: MutableSet<String>, depth: Int) {
        if (depth > MAX_DEPTH) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("properties")?.let { p ->
                    p.keys().forEach { into += it.filter(Char::isLetter).lowercase(java.util.Locale.ROOT) }
                }
                node.keys().forEach { collect(node.opt(it), into, depth + 1) }
            }
            is JSONArray -> for (i in 0 until node.length()) collect(node.opt(i), into, depth + 1)
        }
    }
}
