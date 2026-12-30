package org.ecangi.agent.e2e

import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.VaultInstaller
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Isolated emulator only. Deterministic overlap: synthetic fixture key while real app-root usage exports. */
@RunWith(AndroidJUnit4::class)
class UsageKeyIsolationDeviceTest {
    @Test fun fixtureKeyMustNotQuarantineHealthyAppUsageDuringConcurrentExport() {
        // This test intentionally exercises a potentially destructive quarantine on synthetic records only.
        assertTrue("isolated emulator required", Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        DeviceKey.init(app)
        VaultInstaller.install(app)
        assertNull("no pre-existing test override", DeviceKey.override)
        assertNotNull("actual Android key", DeviceKey.get())
        val vault = requireNotNull(SecureJson.vault)
        assertEquals(app.filesDir.canonicalFile, vault.root.canonicalFile)
        assertFalse("fresh healthy usage must not await owner", "usage.json" in SecureJson.recordsAwaitingOwner())
        val day = LocalDate.parse("2099-12-09")
        val ledger = UsageLedger(File(app.filesDir, "usage.json"))
        ledger.add(day, UsageLedger.Day(1, 10, 3, 5))
        ledger.add(day, UsageLedger.Day(1, 20, 6, 10))
        val before = ledger.exportDays().getJSONObject(day.toString())
        assertEquals("positive control: actual original key reads 2 calls", 2L, before.getLong("calls"))
        val beforeAside = vault.lastAsideAt("usage.json")
        val beforeRow = requireNotNull(vault.load("usage.json"))
        assertNotNull("two real sealed generations", beforeRow.prev)
        val ready = CountDownLatch(1)
        val release = CountDownLatch(1)
        val workerFault = AtomicReference<Throwable?>()
        val worker = thread(name = "isolated-chat-fixture-key") {
            try {
                withChatTrashFixtureKey {
                    ready.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
            } catch (e: Throwable) { workerFault.set(e) }
        }
        var attempt: Result<org.json.JSONObject>? = null
        try {
            assertTrue("fixture-key overlap reached", ready.await(10, TimeUnit.SECONDS))
            attempt = runCatching { ledger.exportDays() }
        } finally {
            release.countDown()
            worker.join(10_000)
        }
        assertFalse("fixture worker finished", worker.isAlive)
        assertNull("fixture worker healthy", workerFault.get())
        val afterRow = vault.load("usage.json")
        val afterAside = vault.lastAsideAt("usage.json")
        val ownerPending = "usage.json" in SecureJson.recordsAwaitingOwner()
        Log.i("EAGLE_USAGE_KEY_BOUNDARY", "control=true exportDuringFixture=${attempt?.isSuccess} presentAfter=${afterRow != null} asideChanged=${beforeAside != afterAside} ownerPending=$ownerPending")
        assertTrue("another test's fixture key must not quarantine healthy usage or fail actual export", attempt?.isSuccess == true)
        assertNotNull("original encrypted row must remain", afterRow)
        assertArrayEquals(beforeRow.body, afterRow!!.body)
        assertEquals(beforeAside, afterAside)
        assertFalse(ownerPending)
        assertEquals(before.toString(), ledger.exportDays().getJSONObject(day.toString()).toString())
    }
}
