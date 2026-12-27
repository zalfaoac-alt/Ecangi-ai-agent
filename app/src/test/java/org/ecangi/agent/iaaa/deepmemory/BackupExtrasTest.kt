package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.provider.list
import org.ecangi.agent.iaaa.provider.get

import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.ModelExam
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals.Status
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

/** EAG-014 step 2: synthetic fixtures only, a test key, no Android, no network. */
class BackupExtrasTest {
    private class MapSettings(val map: MutableMap<String, Any> = mutableMapOf()) : BackupExtras.SettingsAccess {
        override fun read(store: String, key: String) = map["$store/$key"]
        override fun writeIfAbsent(store: String, key: String, value: Any): Boolean =
            if (map.containsKey("$store/$key")) false else { map["$store/$key"] = value; true }
    }

    private class ProviderRecords : DynamicProviderRegistry.Records {
        var data = ""
        override fun read() = data
        override fun write(value: String) { data = value }
    }

    @Test fun unreadableProviderRegistryDoesNotEraseOrBlockOtherMemoryBackupSections() {
        val broken = DynamicProviderRegistry(object : DynamicProviderRegistry.Records {
            override fun read(): String = error("encrypted provider registry unavailable")
            override fun write(value: String) = error("must never reset or write")
        })
        val json = BackupExtras.export(BackupExtras.Stores.of(a, MapSettings(), broken))
        assertTrue(json.optBoolean("provider_settings_unreadable"))
        assertFalse(json.has(DynamicProviderBackup.FIELD))
        assertTrue(json.has("promises"))
        assertTrue(json.has("usage"))
        assertTrue(BackupExtras.parse(json)!!.providersMissing)
    }

    @Test fun dynamicProviderRecoveryPreservesConfigurationButNeverCredentialsOrGrants() {
        val src = DynamicProviderRegistry(ProviderRecords())
        val config = BackupModel.of("Example provider", "https://example.invalid/v1", "model-1", "1", "2")!!
        val active = src.qualify(src.add(config, "test-only-secret", paid = true), ModelExam.Result.PASSED, share =
            true)!!
        val second = src.add(config.copy(name = "Second"), "second-secret", paid = true)
        val source = BackupExtras.Stores.of(a, MapSettings(), src)
        val json = BackupExtras.export(source)
        val raw = json.toString()
        assertFalse(raw.contains("test-only-secret"))
        assertFalse(raw.contains("second-secret"))
        val parsed = BackupExtras.parse(JSONObject(raw))!!
        val destRegistry = DynamicProviderRegistry(ProviderRecords())
        // A locally configured ID is retained exactly, even if an older backup disagrees.
        destRegistry.restoreSettings(src.exportSettings())
        destRegistry.edit(active.id, config.copy(name = "Local name"), "local-key", paid = true)
        destRegistry.remove(second.id)
        val destination = BackupExtras.Stores.of(b, MapSettings(), destRegistry)
        BackupExtras.restore(destination, parsed)
        BackupExtras.restore(destination, parsed)
        assertEquals(2, destRegistry.list().size)
        assertEquals("Local name", destRegistry.get(active.id)!!.model.name)
        assertEquals("local-key", destRegistry.get(active.id)!!.credential)
        val restored = destRegistry.get(second.id)!!
        assertEquals(second.model, restored.model)
        assertEquals("", restored.credential)
        assertFalse(restored.enabled)
        assertFalse(restored.eligible)
        assertFalse(restored.paid)
    }

    @Test fun invalidProviderBackupIsRejectedBeforeRestore() {
        val good = BackupExtras.export(BackupExtras.Stores.of(a, MapSettings()))
        good.put("dynamic_providers", JSONArray().put(JSONObject().put("id", "not-a-uuid")))
        assertTrue(runCatching { BackupExtras.parse(good) }.isFailure)
    }

    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private lateinit var a: File
    private lateinit var b: File
    private val hash1 = "a".repeat(64)
    private val hash2 = "b".repeat(64)
    private val day1 = LocalDate.parse("2026-12-01")
    private val day2 = LocalDate.parse("2026-12-02")

    @Before fun setUp() {
        DeviceKey.override = { key }
        a = Files.createTempDirectory("extras-a").toFile(); b = Files.createTempDirectory("extras-b").toFile()
    }

    @After fun tearDown() { DeviceKey.override = null; SecureJson.setAside = null; SecureJson.recovered = null;
        a.deleteRecursively(); b.deleteRecursively() }

    private fun source(id: String, url: String, hash: String) =
        SourceLedger.Entry(id, url, 1_700_000_000, 200, hash, 1234)

    private fun seededSource(settings: MapSettings): BackupExtras.Stores {
        val s = BackupExtras.Stores.of(a, settings)
        s.usage.mergeDays(mapOf(day1 to UsageLedger.Day(3, 100, 10, 50), day2 to UsageLedger.Day(2, 40, 0, 20)))
        s.sources.mergeFrom(listOf(source("s1", "https://news.example/a", hash1),
            source("s2", "https://api.example/x?k=sk-ABCDEFGHIJKLMNOPQRSTUV", hash2)))
        s.events.record(FailureLog.Kind.TOOL_FAILURE, "web_search", "card 4111 1111 1111 1111 timed out", now = 10)
        s.events.record(FailureLog.Kind.PROVIDER_ERROR, "deepseek", "HTTP 503", now = 20)
        s.decisions.set("p1", Status.APPROVED); s.decisions.set("p2", Status.LATER)
        return s
    }

    private fun roundTrip(s: BackupExtras.Stores): BackupExtras.Parsed =
        requireNotNull(BackupExtras.parse(JSONObject(BackupExtras.export(s).toString())))

    @Test fun everyStoreTravelsAndRestoreOnlyAddsWhatThisPhoneLacks() {
        val source = MapSettings(mutableMapOf("eagle_approved_avatar_ui/selected" to "LEO", "eagle_beep/muted" to true))
        val parsed = roundTrip(seededSource(source))

        val destSettings = MapSettings()
        val dest = BackupExtras.Stores.of(b, destSettings)
        dest.usage.mergeDays(mapOf(day1 to UsageLedger.Day(1, 1, 1, 1)))
        dest.decisions.set("p1", Status.REJECTED)

        val counts = BackupExtras.restore(dest, parsed)
        assertEquals(BackupExtras.Counts(days = 1, sources = 1, events = 2, decisions = 1, settings = 1), counts)
        assertEquals("a day already here is kept", UsageLedger.Day(1, 1, 1, 1), dest.usage.day(day1))
        assertEquals(UsageLedger.Day(2, 40, 0, 20), dest.usage.day(day2))
        assertEquals(listOf("https://news.example/a"), dest.sources.list().map { it.url })
        assertEquals(Status.REJECTED, dest.decisions.all()["p1"]);
            assertEquals(Status.LATER, dest.decisions.all()["p2"])
        assertEquals("LEO", destSettings.map["eagle_approved_avatar_ui/selected"])
        assertNull(destSettings.map["eagle_beep/muted"])
        val examples = dest.events.strict().map { it.example }
        assertFalse("a card number never leaves in the backup", examples.any { "4111" in it })
        assertTrue(examples.contains("HTTP 503"))

        assertEquals("running the same restore again changes nothing",
            BackupExtras.Counts(0, 0, 0, 0, 0), BackupExtras.restore(dest, parsed))
    }

    @Test fun promisesRoundTripToAnotherDeviceKeyKeepLocalDispositionAndReadOldBackup() {
        val source = BackupExtras.Stores.of(a, MapSettings())
        val owed = PromiseRecord("p1", PromiseKind.OWED_BY_OWNER, "A Reader", "reader@example.invalid",
            "I will send the file.", day1, "thread-a", "message-a", "I will send the file.", 1L,
            PromiseStatus.DONE)
        val incoming = owed.copy(id = "p2", kind = PromiseKind.OWED_TO_OWNER, sourceThreadId = "thread-b",
            sourceMessageId = "message-b", due = null, status = PromiseStatus.DISMISSED)
        source.promises.merge(listOf(owed, incoming))
        val exported = BackupExtras.export(source)
        val legacy = JSONObject(exported.toString()).apply { remove("promises") }
        assertTrue(requireNotNull(BackupExtras.parse(legacy)).promises.isEmpty())
        val payload = JSONObject().put("format", "eagle-memory")
            .put("version", 1).put(BackupExtras.FIELD, exported).toString()
        val pass = java.util.UUID.randomUUID().toString().toCharArray()
        val input = try {
            val archive = PhoneTransferFile.seal(payload, pass)
            assertTrue(MemoryCrypto.isBackup(archive))
            assertFalse(archive.decodeToString().contains(owed.evidenceQuote))
            PhoneTransferFile.parse(archive, pass)
        } finally {
            pass.fill('\u0000')
        }
        val parsed = requireNotNull(input.extras)
        assertEquals(listOf(owed, incoming), parsed.promises)
        assertFalse(input.empty)

        // A new device has a different local encryption key, not a copy of the source key.
        val destinationKey = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        DeviceKey.override = { destinationKey }
        val dest = BackupExtras.Stores.of(b, MapSettings())
        val kept = owed.copy(id = "local-p1", status = PromiseStatus.DISMISSED)
        dest.promises.merge(listOf(kept))
        BackupExtras.restore(dest, parsed)
        BackupExtras.restore(dest, parsed)
        assertEquals(listOf(kept, incoming), BackupExtras.Stores.of(b, MapSettings()).promises.load())
        val sealed = File(b, PromiseStore.FILE_NAME).readBytes()
        assertTrue(MemoryCrypto.isSealed(sealed))
        assertTrue(runCatching { MemoryCrypto.open(key, sealed) }.isFailure)
    }

    @Test fun malformedPromisesSectionIsRejectedBeforeRestore() {
        val source = BackupExtras.Stores.of(a, MapSettings())
        val exported = BackupExtras.export(source)
        val malformed = exported.put("promises", JSONArray().put(JSONObject().put("id", "p1")))
        assertTrue(runCatching { BackupExtras.parse(malformed) }.isFailure)
        assertEquals(emptyList<String>(), b.list()!!.toList())
    }

    @Test fun aSourceAddressCarryingASecretIsLeftOutOfTheBackup() {
        val exported = BackupExtras.export(seededSource(MapSettings()))
        val urls = (0 until exported.getJSONArray("sources").length()).map {
            exported.getJSONArray("sources").getJSONObject(it).getString("url") }
        assertEquals(listOf("https://news.example/a"), urls)
    }

    @Test fun eachMalformedSectionIsRejectedBeforeAnyWrite() {
        val good = BackupExtras.export(seededSource(MapSettings()))
        fun broken(edit: (JSONObject) -> Unit) = JSONObject(good.toString()).also(edit)
        val cases = mapOf(
            "version" to broken { it.put("v", 2) },
            "usage day" to broken { it.getJSONObject("usage").put("yesterday",
            JSONObject().put("calls", 1).put("input", 1).put("cached", 1).put("output", 1)) },
            "usage count" to broken { it.getJSONObject("usage").getJSONObject(day1.toString()).put("calls", -5) },
            "hash" to broken { it.getJSONArray("sources").getJSONObject(0).put("contentHash", "xyz") },
            "scheme" to broken { it.getJSONArray("sources").getJSONObject(0).put("url", "file:///data/secret") },
            "duplicate id" to broken {
            it.getJSONArray("sources").put(JSONObject(it.getJSONArray("sources").getJSONObject(0).toString())) },
            "event kind" to broken { it.getJSONArray("events").getJSONObject(0).put("kind", "ANYTHING") },
            "decision" to broken { it.getJSONObject("decisions").put("p9", "MAYBE") },
            "setting type" to broken { it.put("settings",
            JSONArray().put(JSONObject().put("store", "eagle_approved_avatar_ui").put("key", "selected").put("value",
            5))) }
        )
        cases.forEach { (name, json) ->
            assertTrue("$name must be rejected", runCatching {
                BackupExtras.parse(json) }.exceptionOrNull() is Exception)
        }
        assertEquals("nothing was written by validation", emptyList<String>(), b.list()!!.toList())
    }

    @Test fun aDamagedSourceLedgerDoesNotStopTheRestOfTheBackup() {
        val s = seededSource(MapSettings())
        File(a, "source_ledger.json").writeText("not a ledger")
        val exported = BackupExtras.export(s)
        assertTrue(exported.getBoolean("sources_unreadable"))
        assertEquals(0, exported.getJSONArray("sources").length())
        assertEquals(2, exported.getJSONArray("events").length())
        assertNotNull(BackupExtras.parse(JSONObject(exported.toString())))
    }

    @Test fun aSettingFromANewerVersionIsSkippedNotFatal() {
        val json = BackupExtras.export(seededSource(MapSettings())).put("settings",
            JSONArray().put(JSONObject().put("store", "future_store").put("key", "x").put("value", 1)))
        assertEquals(emptyList<Any>(), requireNotNull(BackupExtras.parse(json)).settings)
    }

    @Test fun aMissingKeyDuringRestoreThrowsAndLeavesTheSealedLogUntouched() {
        val parsed = roundTrip(seededSource(MapSettings()))
        val dest = BackupExtras.Stores.of(b, MapSettings())
        dest.events.record(FailureLog.Kind.LOW_VERIFICATION, "answer", "local only", now = 5)
        val log = File(b, "improvement_log.json"); val before = log.readBytes()
        DeviceKey.override = { null }
        assertTrue(runCatching { dest.events.mergeFrom(parsed.events) }.exceptionOrNull() is SecureJson.Damaged)
        assertArrayEquals(before, log.readBytes())
        DeviceKey.override = { key }
        assertEquals(listOf("local only"), dest.events.strict().map { it.example })
    }

    @Test fun restoreInputValidatesTheExtrasSection() {
        val extras = BackupExtras.export(seededSource(MapSettings()))
        val root = JSONObject().put("format", "eagle-memory").put("version", 1).put(BackupExtras.FIELD, extras)
        val input = MemoryRestoreInput.parse(root.toString())
        assertNotNull(input.extras); assertFalse(input.empty)
        extras.put("v", 7)
        assertTrue(runCatching { MemoryRestoreInput.parse(root.put(BackupExtras.FIELD, extras).toString()) }.isFailure)
        assertNull(MemoryRestoreInput.parse(JSONObject().put("format", "eagle-memory").put("version", 1)
            .put("facts", JSONArray()).toString()).extras)
    }
}
