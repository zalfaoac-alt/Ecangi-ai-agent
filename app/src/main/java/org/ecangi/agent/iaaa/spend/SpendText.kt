package org.ecangi.agent.iaaa.spend

import android.content.Context
import org.ecangi.agent.R

/** What the owner reads when a paid provider may not be used: he set no budget, or it is reached. */
internal object SpendText {
    fun closed(context: Context, name: String, now: SpendMeter.Status, spent: Long = now.month): String {
        val budget = now.budget ?: return context.getString(R.string.spend_budget_unset, name)
        return context.getString(R.string.spend_budget_reached, name, SpendMeter.usd(spent), SpendMeter.usd(budget))
    }

    /** Pure: what the model is told, so that it tells him why the tool did not run and what he can do. */
    fun refusal(name: String): String = org.json.JSONObject().put("success", false).put("error", org.json.JSONObject()
        .put("code", "BUDGET_REACHED").put("message", "This tool may charge, and the owner set no monthly budget for " +
            "$name, or it is used up. Nothing was sent. Tell him, and that he can set or raise it in Settings, " +
            "API keys, Spending.")).toString()
}
