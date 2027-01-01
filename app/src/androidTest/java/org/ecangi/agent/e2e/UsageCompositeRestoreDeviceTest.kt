package org.ecangi.agent.e2e

import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.deepmemory.BackupExtras
import org.ecangi.agent.iaaa.deepmemory.BackupLedger
import org.ecangi.agent.iaaa.deepmemory.BackupProblem
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

/** Dedicated fresh emulator only. Actual owner-selected sealed restore with synthetic previous usage. */
@RunWith(AndroidJUnit4::class)
class UsageCompositeRestoreDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val day = LocalDate.parse("2026-12-09")
    private val incomingDay = day.plusDays(1)
    private val password = "synthetic composite recovery"
    private fun usage() = UsageLedger(File(ctx.filesDir, "usage.json"))
    private fun sealed(id: String, text: String, countDay: LocalDate): File {
        val json = MemoryBackup.build(JSONArray().put(JSONObject().put("id", id).put("text", text)
            .put("kind", "FACT").put("created", 1).put("updated", 2)), JSONObject(), emptyList())
            .put("version", 2).put("explicit_notes", JSONObject()
                .put("active", JSONArray()).put("trash", JSONArray()).put("deleted", JSONArray()))
            .put("extras", JSONObject().put("v", 1).put("usage", JSONObject().put(countDay.toString(),
                JSONObject().put("calls", 1).put("input", 10).put("cached", 4).put("output", 5))))
        val salt = MemoryCrypto.newSalt()
        return File(ctx.cacheDir, "$id.eagle").apply {
            writeBytes(MemoryBackup.seal(MemoryCrypto.passphraseKey(password.toCharArray(), salt), salt, json.toString()))
        }
    }

    @Test fun corruptLatestUsageMustPreserveLastGoodBackupAndAllowVerifiedOwnerRecovery() = runBlocking<Unit> {
        DeviceKey.init(ctx)
        assertNotNull(DeviceKey.get())
        val seed = sealed("composite-local", "Local synthetic fact must be preserved", day)
        assertTrue(MemoryBackup.restore(ctx, Uri.fromFile(seed), password.toCharArray()).contains("verified"))
        val local = requireNotNull(DeepMemory.facts(ctx).get("composite-local"))
        assertTrue(MemoryBackup.setPassphrase(ctx, password.toCharArray()))
        MemoryBackup.autoBackup(ctx, everywhere = true)
        val prior = requireNotNull(BackupLedger(ctx).phone.newest())
        val priorBytes = prior.readBytes()
        val portable = File(ctx.cacheDir, "last-good-composite.eagle")
        MemoryBackup.exportTransfer(ctx, Uri.fromFile(portable), password.toCharArray())
        val priorPortable = portable.readBytes()
        val vault = requireNotNull(SecureJson.vault)
        val good = requireNotNull(vault.load("usage.json")).body
        assertTrue(MemoryCrypto.isSealed(good))
        vault.store("usage.json", good.copyOf(20)) // synthetic broken latest, valid actual preceding ciphertext
        assertArrayEquals(good, requireNotNull(vault.load("usage.json")).prev)
        assertFalse(usage().measuredDay(day, ZoneOffset.UTC).complete)
        assertTrue(usage().measuredPeriod(day, ZoneOffset.UTC).second.partial)
        assertFalse(MemoryBackup.autoBackup(ctx, everywhere = true))
        assertEquals(BackupProblem.MEMORY_UNREADABLE, BackupLedger(ctx).problem)
        assertArrayEquals(priorBytes, prior.readBytes())
        assertArrayEquals(priorBytes, requireNotNull(BackupLedger(ctx).phone.newest()).readBytes())
        assertTrue(runCatching { MemoryBackup.exportTransfer(ctx, Uri.fromFile(portable), password.toCharArray()) }.isFailure)
        assertArrayEquals(priorPortable, portable.readBytes())
        Log.i("EAGLE_COMPOSITE_USAGE", "BEFORE_RESTORE partial=true goodAutoPreserved=true goodExportPreserved=true")
        val incoming = sealed("composite-incoming", "Incoming synthetic fact must be restored", incomingDay)
        val result = runCatching { MemoryBackup.restore(ctx, Uri.fromFile(incoming), password.toCharArray()) }
        val restored = DeepMemory.facts(ctx).get("composite-incoming")
        val kept = DeepMemory.facts(ctx).get(local.id) == local
        val period = usage().measuredPeriod(day, ZoneOffset.UTC)
        Log.i("EAGLE_COMPOSITE_USAGE", "AFTER_RESTORE success=${result.isSuccess} pending=${MemoryBackup.restorePending(ctx)} " +
            "localKept=$kept incomingPresent=${restored != null} localPartial=${!period.first.complete} " +
            "error=${result.exceptionOrNull()?.javaClass?.simpleName}")
        assertTrue("Existing local fact must not be changed", kept)
        assertFalse("Lost usage generation must never silently become complete", period.first.complete)
        assertTrue(period.second.partial)
        assertTrue("Valid owner-selected sealed backup must provide a recoverable path without discarding memory: " +
            result.exceptionOrNull()?.message, result.isSuccess && result.getOrNull()!!.contains("verified"))
        assertNotNull(restored)
        assertNotNull(usage().recordedDay(incomingDay))
        assertFalse(MemoryBackup.restorePending(ctx))
        MemoryBackup.autoBackup(ctx, everywhere = true)
        val resumed = File(ctx.cacheDir, "recovered-composite.eagle")
        MemoryBackup.exportTransfer(ctx, Uri.fromFile(resumed), password.toCharArray())
        val saved = JSONObject(MemoryBackup.openBytes(resumed.readBytes(), password.toCharArray()))
        assertTrue(saved.getJSONObject("extras").getJSONObject("usage").getJSONObject(day.toString()).getBoolean("partial"))
        val extras = saved.getJSONObject("extras")
        assertEquals(2, extras.getInt("v"))
        assertTrue(extras.getBoolean("usage_history_incomplete"))
        val parsed = requireNotNull(BackupExtras.parse(extras))
        assertTrue(parsed.usageHistoryIncomplete)
        val transferred = File(ctx.cacheDir, "synthetic-restored-usage.json")
        UsageLedger(transferred).mergeDays(parsed.usage, parsed.usageHistoryIncomplete)
        val reopened = UsageLedger(transferred)
        assertTrue(reopened.exportSnapshot().historyIncomplete)
        assertEquals(usage().recordedDay(incomingDay), reopened.recordedDay(incomingDay))
        assertFalse(reopened.measuredDay(day.minusDays(2), ZoneOffset.UTC).complete)
        val absent = day.minusDays(2)
        assertNull(usage().recordedDay(absent))
        assertFalse("An unknown lost day must never be certified as zero", usage().measuredDay(absent, ZoneOffset.UTC).complete)
        assertTrue(usage().measuredPeriod(absent, ZoneOffset.UTC).second.partial)
        assertTrue("The actual damaged ciphertext must still be retained", vault.asideRows().filter { it.name == "usage.json" }
            .any { vault.asideBody(it.id)?.contentEquals(good.copyOf(20)) == true })
        val completed = usage().recordedDay(incomingDay)
        assertNotNull(completed)
        usage().add(incomingDay, UsageLedger.Day(1, 1, 0, 1))
        assertTrue(usage().exportSnapshot().historyIncomplete)
        assertFalse(usage().measuredDay(absent, ZoneOffset.UTC).complete)
        assertTrue(runCatching { BackupExtras.parse(JSONObject(extras.toString()).put("v", 1)) }.isFailure)
        assertTrue(runCatching { BackupExtras.parse(JSONObject(extras.toString()).put("usage_history_incomplete", false)) }.isFailure)
    }
}
