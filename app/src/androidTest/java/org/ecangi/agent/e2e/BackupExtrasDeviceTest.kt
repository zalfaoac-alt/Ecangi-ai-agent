package org.ecangi.agent.e2e

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.deepmemory.BackupExtras
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/**
 * EAG-014 step 2 on a real emulator: the real restore path, the real Android Keystore device key and real
 * SharedPreferences. Synthetic records only; every touched file and preference key is removed afterwards.
 */
@RunWith(AndroidJUnit4::class)
class BackupExtrasDeviceTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = listOf("usage.json", "source_ledger.json", "improvement_log.json", "improvement_decisions.json")
    private val day = LocalDate.parse("2026-11-30")
    private val url = "https://fixture.example/extras-device-test"

    private fun clean() {
        files.forEach { n -> ctx.filesDir.listFiles { f -> f.name.startsWith(n) }?.forEach { it.delete() } }
        files.forEach { org.ecangi.agent.iaaa.deepmemory.SecureJson.vault?.remove(it) }   // unified vault records
        BackupExtras.SETTINGS.forEach { s -> ctx.getSharedPreferences(s.store, Context.MODE_PRIVATE).edit().remove(s.key).commit() }
        File(ctx.cacheDir, "extras-backup.json").delete()
    }

    @Before fun setUp() { DeviceKey.override = null; DeviceKey.init(ctx); clean() }
    @After fun tearDown() = clean()

    private fun backupFile(extras: JSONObject): Uri {
        val root = JSONObject().put("format", "eagle-memory").put("version", 1).put("exported", 1L)
            .put("facts", JSONArray()).put(BackupExtras.FIELD, extras)
        val f = File(ctx.cacheDir, "extras-backup.json").apply { writeText(root.toString()) }
        return Uri.fromFile(f)
    }

    private fun extras(): JSONObject = JSONObject().put("v", 1)
        .put("usage", JSONObject().put(day.toString(), JSONObject().put("calls", 4).put("input", 400).put("cached", 40).put("output", 90)))
        .put("sources", JSONArray().put(JSONObject().put("sourceId", "dev-1").put("url", url).put("fetchedAt", 1_700_000_000L)
            .put("httpCode", 200).put("contentHash", "c".repeat(64)).put("contentLength", 321)))
        .put("events", JSONArray().put(JSONObject().put("time", 42L).put("kind", "TOOL_FAILURE").put("key", "web_search").put("example", "device fixture")))
        .put("decisions", JSONObject().put("device-p1", "APPROVED"))
        .put("settings", JSONArray()
            .put(JSONObject().put("store", "eagle_voice").put("key", "recognition").put("value", "CLOUD"))
            .put(JSONObject().put("store", "eagle_voice_output").put("key", "muted").put("value", true))
            .put(JSONObject().put("store", "eagle_approved_avatar_ui").put("key", "selected").put("value", "LEO")))

    @Test fun realRestoreAddsLedgersAndSettingsSealedWithTheDeviceKeyAndIsSafeToRepeat() = runBlocking<Unit> {
        assertTrue("the real Keystore key must be available on the emulator", DeviceKey.get() != null)
        ctx.getSharedPreferences("eagle_voice", Context.MODE_PRIVATE).edit().putString("recognition", "LOCAL").commit()
        val uri = backupFile(extras())

        val first = MemoryBackup.restore(ctx, uri)
        assertTrue(first, first.contains("usage days: 1, sources: 1, improvement events: 1, decisions: 1, settings: 2"))
        assertEquals(UsageLedger.Day(4, 400, 40, 90), UsageLedger(File(ctx.filesDir, "usage.json")).day(day))
        assertEquals(listOf(url), SourceLedger(ctx.filesDir).list().map { it.url })
        assertEquals(listOf("device fixture"), FailureLog(File(ctx.filesDir, "improvement_log.json")).strict().map { it.example })
        assertEquals(ImprovementProposals.Status.APPROVED,
            ImprovementProposals.Decisions(File(ctx.filesDir, "improvement_decisions.json")).all()["device-p1"])
        assertEquals("a setting already on this phone wins", "LOCAL",
            ctx.getSharedPreferences("eagle_voice", Context.MODE_PRIVATE).getString("recognition", null))
        assertTrue(ctx.getSharedPreferences("eagle_voice_output", Context.MODE_PRIVATE).getBoolean("muted", false))
        assertEquals("LEO", ctx.getSharedPreferences("eagle_approved_avatar_ui", Context.MODE_PRIVATE).getString("selected", null))
        val vault = requireNotNull(org.ecangi.agent.iaaa.deepmemory.SecureJson.vault)
        assertTrue("sealed with the device key", MemoryCrypto.isSealed(vault.load("improvement_log.json")!!.body))
        assertTrue("sealed with the device key", MemoryCrypto.isSealed(vault.load("source_ledger.json")!!.body))

        val again = MemoryBackup.restore(ctx, uri)
        assertTrue(again, again.contains("usage days: 0, sources: 0, improvement events: 0, decisions: 0, settings: 0"))

        val exported = BackupExtras.export(BackupExtras.Stores.forApp(ctx))
        assertTrue(exported.getJSONObject("usage").has(day.toString()))
        assertEquals(url, exported.getJSONArray("sources").getJSONObject(0).getString("url"))
        assertEquals(3, exported.getJSONArray("settings").length())
    }

    @Test fun aMalformedExtrasSectionIsRefusedBeforeAnyStoreIsWritten() = runBlocking<Unit> {
        val bad = extras().apply { getJSONArray("sources").getJSONObject(0).put("contentHash", "not-a-hash") }
        val error = runCatching { MemoryBackup.restore(ctx, backupFile(bad)) }.exceptionOrNull()
        assertTrue("restore must refuse: $error", error != null)
        files.forEach { assertFalse("$it must not be written", File(ctx.filesDir, it).exists() ||
            org.ecangi.agent.iaaa.deepmemory.SecureJson.vault?.load(it) != null) }
        assertFalse(ctx.getSharedPreferences("eagle_voice_output", Context.MODE_PRIVATE).contains("muted"))
    }
}
