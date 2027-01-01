package org.ecangi.agent.iaaa.spend

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpendTextTest {
    @Test fun aRefusedToolSaysThatNothingWasSentAndWhatHeCanDo() {
        val refusal = JSONObject(SpendText.refusal("Composio"))
        assertFalse(refusal.getBoolean("success"))
        assertEquals("BUDGET_REACHED", refusal.getJSONObject("error").getString("code"))
        val message = refusal.getJSONObject("error").getString("message")
        assertTrue("Nothing was sent" in message && "Composio" in message && "Settings" in message)
    }
}
