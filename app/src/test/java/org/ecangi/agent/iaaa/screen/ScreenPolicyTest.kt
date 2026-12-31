package org.ecangi.agent.iaaa.screen

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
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

    @Test fun tradingCardAndTransferAppsWithPlainPackageNamesAreBlockedToo() {
        listOf("com.etoro.openbook", "com.robinhood.android", "com.venmo", "com.blom.mobile", "com.fransabank.app",
            "com.visa.checkout").forEach { assertTrue(it, ScreenPolicy.isBlockedPackage(it)) }
        listOf("com.google.android.apps.maps", "com.android.chrome", "org.telegram.messenger")
            .forEach { assertFalse(it, ScreenPolicy.isBlockedPackage(it)) }
    }

    @Test fun irreversibleButtonsAreLeftToTheOwner() {
        listOf("Send", "Pay now", "Delete", "Confirm order", "إرسال", "حذف", "Envoyer", "Supprimer").forEach {
            assertTrue(it, ScreenPolicy.isSensitive(it))
        }
        listOf("Albums", "Wi-Fi", "Search", "الصور", "Paramètres").forEach {
            assertFalse(it, ScreenPolicy.isSensitive(it)) }
    }

    @Test fun resetEraseAndWipeButtonsAreNeverPressedByEagle() {
        listOf("Erase all data (factory reset)", "Reset phone", "Factory data reset", "Wipe data", "Format SD card",
            "Réinitialiser le téléphone", "Effacer toutes les données", "إعادة ضبط المصنع", "مسح جميع البيانات",
            "اعادة تعيين الهاتف").forEach { assertTrue(it, ScreenPolicy.isSensitive(it)) }
        listOf("Wi-Fi", "Display", "Battery", "الشاشة", "Affichage")
            .forEach { assertFalse(it, ScreenPolicy.isSensitive(it)) }
    }

    @Test fun erasingThePhoneRemovingAppsAndMovingMoneyAreLeftToTheOwner() {
        listOf("Erase all data", "Factory data reset", "Reset phone", "Reset", "Format SD card", "Wipe", "Clear data",
            "Uninstall", "Withdraw", "Deposit", "Donate", "Place bid", "Book now", "Publish", "Submit",
            "محو كل البيانات", "مسح جميع البيانات", "امسح كل شي", "إعادة ضبط المصنع", "إعادة تعيين الهاتف",
            "إلغاء التثبيت", "إزالة الحساب", "سحب", "سحب الرصيد", "تبرّع", "نشر",
            "Effacer toutes les données", "Réinitialiser le téléphone", "Désinstaller", "Retirer", "Publier").forEach {
            assertTrue(it, ScreenPolicy.isSensitive(it))
        }
        listOf("Posts", "Presets", "Video format", "Clear search", "مسح رمز QR", "منشورات", "المصنع", "Settings",
            "Display", "Battery").forEach { assertFalse(it, ScreenPolicy.isSensitive(it)) }
    }

    @Test fun tradingAndTransferAppsAreBlockedByPackageAndByName() {
        listOf("com.etoro.openbook", "net.metaquotes.metatrader5", "com.robinhood.android", "com.kraken.trade",
            "com.bybit.app", "com.okinc.okex.gp", "com.kubi.kucoin", "com.venmo", "co.uk.getmondo",
            "de.number26.android", "io.metamask", "atws.app", "com.tradingview.tradingviewapp", "com.Plus500", "com.xm.webapp",
            "com.exness.android.pa", "com.ledger.live", "eToro", "MetaTrader 5", "Kraken Pro", "OKX", "N26", "Suyool",
            "TradingView", "XM", "Ledger Live").forEach { assertTrue(it, ScreenPolicy.isBlockedPackage(it)) }
        listOf("com.google.android.youtube", "com.instagram.android", "com.google.android.gm", "com.spotify.music",
            "com.google.android.calendar", "com.samsung.android.messaging", "com.sec.android.gallery3d",
            "com.google.android.apps.maps", "com.facebook.katana", "org.telegram.messenger", "Investigation").forEach {
            assertFalse(it, ScreenPolicy.isBlockedPackage(it))
        }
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

    @Test fun lebaneseMoneyAppsAreBlockedByPackageAndName() {
        listOf("com.omt.omtpay", "money.whish.android", "com.westernunion.moneytransferr3app.lb",
            "com.commbank.netbank", "com.moneygram.android", "OMT Pay", "Whish", "Western Union", "CommBank").forEach {
            assertTrue(it, ScreenPolicy.isBlockedPackage(it))
        }
        listOf("Camera", "Settings", "Maps", "com.android.camera").forEach {
            assertFalse(it, ScreenPolicy.isBlockedPackage(it)) }
    }

    @Test fun stopAllAndResumeNotifyTheFloatingButton() {
        val seen = mutableListOf<Boolean>()
        val listener: (Boolean) -> Unit = { seen += it }
        ScreenPolicy.addStopListener(listener)
        ScreenPolicy.stopAll()
        assertTrue(ScreenPolicy.stopped.get())
        ScreenPolicy.resume()
        assertFalse(ScreenPolicy.stopped.get())
        ScreenPolicy.removeStopListener(listener)
        ScreenPolicy.stopAll(); ScreenPolicy.resume()
        assertEquals(listOf(true, false), seen)
    }

    @Test fun ownerStopCannotBeLiftedByAnOrdinaryResumeEvenWithoutAttachedStorage() {
        ScreenPolicy.stopAll(byOwner = true)
        try {
            ScreenPolicy.resume()
            assertTrue(ScreenPolicy.stopped.get())
        } finally {
            ScreenPolicy.resume(byOwner = true)
        }
        assertFalse(ScreenPolicy.stopped.get())
    }

    @Test fun stopCancelsTheRunningRequest() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val run = async {
            runCatching { ScreenPolicy.stoppable { started.complete(Unit); awaitCancellation() } }.exceptionOrNull()
        }
        started.await()
        ScreenPolicy.stopAll()
        assertTrue(run.await() is CancellationException)
        ScreenPolicy.resume()
    }

    @Test fun stoppedRequestCannotEnterItsBodyAndResumeAllowsNewWork() = runBlocking {
        ScreenPolicy.stopAll()
        try {
            var entered = false
            val result = runCatching { ScreenPolicy.stoppable { entered = true } }
            assertFalse("Stopped work must not start", entered)
            assertTrue(result.exceptionOrNull() is CancellationException)
        } finally {
            ScreenPolicy.resume()
        }
        assertEquals(42, ScreenPolicy.stoppable { 42 })
    }

    @Test fun stoppableReturnsTheResultWhenNotStopped() = runBlocking {
        assertEquals(42, ScreenPolicy.stoppable { 42 })
    }

    @Test fun switchingScreenControlOffRefusesScreenActionsButCancelsAndBroadcastsNothing() = runBlocking {
        val heard = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        val listener: (Boolean) -> Unit = { heard += it }   // what Radar, Overnight and MCP register
        ScreenPolicy.addStopListener(listener)
        try {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val run = async { ScreenPolicy.stoppable { started.complete(Unit); release.await(); 7 } }
            started.await()
            ScreenPolicy.moduleOff.set(true)   // exactly what ScreenModule.stop() does
            release.complete(Unit)
            assertEquals("a running request, e.g. a night step, is not cancelled", 7, run.await())
            assertTrue("nobody hears a module switch-off: $heard", heard.isEmpty())
            assertFalse(ScreenPolicy.stopped.get())
            ScreenPolicy.stopAll()   // the real Stop still reaches every listener
            assertEquals(listOf(true), heard.toList())
        } finally {
            ScreenPolicy.removeStopListener(listener)
            ScreenPolicy.moduleOff.set(false)
            ScreenPolicy.resume()
        }
    }
    @Test fun observationRequiresDistinctTypedRowsAndExactStatus() {
        fun row(index: Int) = JSONObject().put("index", index).put("text", "fixture")
            .put("type", "TextView").put("center", "10,20").put("clickable", true)
            .put("editable", false).put("scrollable", false)
        fun observed(vararg rows: JSONObject) = JSONObject().put("ok", true).put("app", "fixture")
            .put("elements", org.json.JSONArray(rows.toList()))
        assertNotNull(ScreenPolicy.readableObservation(observed(row(1), row(2)).toString()))
        assertNull(ScreenPolicy.readableObservation(observed(row(1), row(1)).toString()))
        assertNull(ScreenPolicy.readableObservation(observed(row(0)).toString()))
        assertNull(ScreenPolicy.readableObservation(observed(row(1)).put("ok", "true").toString()))
        for ((field, value) in listOf("index" to "1", "text" to 7, "type" to false,
            "center" to 10, "clickable" to "true", "editable" to 1, "scrollable" to "false")) {
            assertNull(field, ScreenPolicy.readableObservation(observed(row(1).put(field, value)).toString()))
        }
    }

    @Test fun phoneWalletsWhoseNamesEndInPayAreBlockedAndHarmlessNamesAreNot() {
        listOf("com.samsung.android.spay", "com.samsung.android.samsungpay.gear", "com.eg.android.AlipayGphone",
            "com.google.android.apps.nbu.paisa.user", "com.kakaopay.app", "jp.ne.paypay.android.app", "com.apps.gpay")
            .forEach { assertTrue(it, ScreenPolicy.isBlockedPackage(it)) }
        listOf("com.samsung.android.app.display", "com.google.android.play.games", "com.example.replay",
            "com.android.vending", "com.spotify.music").forEach { assertFalse(it, ScreenPolicy.isBlockedPackage(it)) }
    }
}
