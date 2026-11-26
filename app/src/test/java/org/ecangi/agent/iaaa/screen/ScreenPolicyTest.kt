package org.ecangi.agent.iaaa.screen

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ScreenPolicyTest {
    @Test fun bankingPaymentAndPasswordAppsAreBlocked() {
        listOf("com.bankaudi.mobile", "com.paypal.android.p2pmobile", "com.x8bit.bitwarden",
            "com.google.android.apps.authenticator2", "com.wallet.crypto.trustapp").forEach {
            assertTrue(it, ScreenPolicy.isBlockedPackage(it))
        }
        listOf("com.google.android.apps.photos", "com.android.settings", "com.whatsapp").forEach {
            assertFalse(it, ScreenPolicy.isBlockedPackage(it))
        }
    }

    @Test fun irreversibleButtonsAreLeftToTheOwner() {
        listOf("Send", "Pay now", "Delete", "Confirm order", "إرسال", "حذف", "Envoyer", "Supprimer").forEach {
            assertTrue(it, ScreenPolicy.isSensitive(it))
        }
        listOf("Albums", "Wi-Fi", "Search", "الصور", "Paramètres").forEach { assertFalse(it, ScreenPolicy.isSensitive(it)) }
    }

    @Test fun screenJsonIsNumberedAndMarkedUntrusted() {
        val json = JSONObject(ScreenPolicy.toJson("com.android.settings",
            listOf(ScreenElement(1, "Wi-Fi", "TextView", 0, 100, 200, 160, true, false, false))))
        assertEquals("com.android.settings", json.getString("app"))
        val first = json.getJSONArray("elements").getJSONObject(0)
        assertEquals(1, first.getInt("index"))
        assertEquals("100,130", first.getString("center"))
        assertTrue(json.getString("note").contains("untrusted"))
    }
}
