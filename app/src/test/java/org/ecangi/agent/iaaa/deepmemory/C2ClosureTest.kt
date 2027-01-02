package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

/** C2 closure audit C2-AUD-01..03. Synthetic data, test key. The end-to-end cases run on the emulator
 * (C2RestoreDeviceTest). */
class C2ClosureTest {
    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private lateinit var root: File
    private lateinit var vault: InMemoryVault
    private val day = LocalDate.parse("2026-12-01")
    private val day2 = LocalDate.parse("2026-12-02")

    private class MapSettings(val map: MutableMap<String, Any> = mutableMapOf()) : BackupExtras.SettingsAccess {
        override fun read(store: String, key: String) = map["$store/$key"]
        override fun writeIfAbsent(store: String, key: String, value: Any): Boolean =
            if (map.containsKey("$store/$key")) false else { map["$store/$key"] = value; true }
    }

    @Before fun setUp() {
        DeviceKey.override = { key }
        root = Files.createTempDirectory("c2c").toFile()
        vault = InMemoryVault(root)
        VaultInstaller.installWith(root) { VaultInstaller.Opened(vault, false) }
    }

    @After fun tearDown() {
        SecureJson.vault = null; SecureJson.unavailableRoot = null; SecureJson.vaultDamaged = false;
            SecureJson.acknowledgedAt = 0
        SecureJson.vaultAuthority = false; SecureJson.unresolved = emptySet(); SecureJson.vaultForeign = false
        SecureJson.restoring = false; SecureJson.restoreWriter.remove(); SecureJson.restoreHeld = false;
            SecureJson.setAside = null
        DeviceKey.override = null; root.deleteRecursively()
    }

    private fun f(name: String) = File(root, name)
    private fun damaged(block: () -> Any?) = runCatching(block).exceptionOrNull() is SecureJson.Damaged

    // ---- C2-AUD-02: content, not presence -------------------------------------------------------------------

    private val backup = """{"format":"eagle-memory","version":2,"exported":1,
        "facts":[{"id":"kept","text":"older text","kind":"FACT","created":1,"updated":3},
                 {"id":"newer","text":"backup wins","kind":"FACT","created":1,"updated":9},
                 {"id":"fresh","text":"brand new fact","kind":"FACT","created":1,"updated":5}],
        "summaries":{"tie":{"covered":4,"text":"backup summary"},"more":{"covered":8,"text":"longer backup summary"}},
        "sessions":[{"id":"s","title":"t","messages":[{"role":"user","content":"hello","timestamp":5}],"updatedAt":5}],
        "projects":[],
        "explicit_notes":{"active":[{"id":"n-local","key":"city","value":"from backup","timestamp":1},
                                    {"id":"n-new","key":"pet","value":"cat","timestamp":2}],"trash":[]},
        "extras":{"v":1,"usage":{"2026-12-01":{"calls":5,"input":0,"cached":0,"output":0},"2026-12-02":{"calls":7,"input":0,"cached":0,"output":0}},
          "sources":[],"events":[],"decisions":{},"settings":[]}}"""

    private inner class World {
        val facts = FactStore(f("deepmemory/facts.json"))
        val settings = MapSettings()
        val extras = BackupExtras.Stores.of(root, settings)
        var summaries = JSONObject().put("tie", JSONObject().put("covered", 4).put("text", "local summary"))
            .put("more", JSONObject().put("covered", 2).put("text", "short local"))
        var sessions = emptyList<ChatSession>()
        var notes = SovereignMemory.Snapshot(listOf(SovereignMemory.Entry("n-local", "city", "Beirut", 1)), emptyList())
        fun actual() = MemoryRestoreVerification.Actual(facts, summaries, sessions, emptyList(), notes, extras)
    }

    private fun localState(): World = World().apply {
        facts.mergeFrom(org.json.JSONArray().put(JSONObject().put("id", "kept").put("text",
            "local newer text").put("kind", "FACT").put("created", 1).put("updated", 10))
            .put(JSONObject().put("id", "newer").put("text", "local older text").put("kind", "FACT").put("created",
                1).put("updated", 2)))
        extras.usage.add(day, UsageLedger.Day(1, 0, 0, 0))
    }

    /** What the restore stages do, through the stores' own merges. */
    private fun merge(w: World, input: MemoryRestoreInput) {
        w.facts.mergeFrom(input.facts)
        input.summaries.keys().forEach { k -> val inc = input.summaries.getJSONObject(k)
            if ((w.summaries.optJSONObject(k)?.optInt("covered") ?: -1) < inc.getInt("covered")) w.summaries.put(k,
                inc) }
        w.sessions = input.sessions
        val ids = w.notes.active.map { it.id }.toSet()
        w.notes = SovereignMemory.Snapshot(w.notes.active + input.explicit!!.active.filter { it.id !in ids },
            emptyList())
        BackupExtras.restore(w.extras, input.extras!!)
    }

    @Test fun linkedPromiseReminderIsRecheckedAgainstPersistentScheduleAfterResume() {
        val world = World()
        val entry = org.ecangi.agent.iaaa.schedule.ScheduleStore.Entry("1234abcd", false, "2035-04-05T07:30",
            "Send notes", pinnedInstant = java.time.Instant.parse("2035-04-05T07:30:00Z"))
        val promise = PromiseRecord("p11-linked", PromiseKind.OWED_BY_OWNER, "Fixture", "fixture@example.invalid",
            "Send notes", null, "fixture-thread", "fixture-message", "I will send notes.", 1L,
            reminderHistory = mapOf("2035-04-05T10:30" to entry.id))
        val extras = JSONObject().put("v", 1).put("promises", PromiseStore.encode(listOf(promise)))
            .put("schedules", org.json.JSONArray().put(org.ecangi.agent.iaaa.schedule.ScheduleStore.encode(entry)))
        val input = MemoryRestoreInput.parse(JSONObject().put("format", "eagle-memory").put("version", 1)
            .put(BackupExtras.FIELD, extras).toString())
        val baselineFile = f("p11-linked-baseline.enc")
        MemoryRestoreVerification.Baseline.write(baselineFile,
            MemoryRestoreVerification.Baseline.capture(world.actual(), true, input.extras))
        val unrelated = world.extras.schedules.add(false, "2035-04-06T08:00", "Unrelated")
        BackupExtras.restore(world.extras, requireNotNull(input.extras))
        val stores = BackupExtras.Stores.of(root, world.settings)
        val baseline = requireNotNull(MemoryRestoreVerification.Baseline.read(baselineFile))
        // This synthetic baseline captured a local note. A missing readback must no longer certify it.
        val withoutNotes = MemoryRestoreVerification.Actual(world.facts, world.summaries, world.sessions,
            emptyList(), null, stores)
        assertTrue(MemoryRestoreVerification.verify(input, withoutNotes, baseline).missing.any {
            it.startsWith("explicit notes") })
        val reopened = MemoryRestoreVerification.Actual(world.facts, world.summaries, world.sessions,
            emptyList(), world.notes, stores)
        assertEquals(emptyList<String>(), MemoryRestoreVerification.verify(input, reopened, baseline).missing)
        assertTrue(stores.schedules.get(entry.id)!!.awaitingActivation)
        assertEquals(unrelated, stores.schedules.get(unrelated.id))
        stores.schedules.update(entry.id) { it.copy(pinnedInstant = entry.pinnedInstant!!.plusSeconds(60)) }
        assertEquals(listOf("linked promise reminders (1)"),
            MemoryRestoreVerification.verify(input, reopened, baseline).missing)
        assertEquals(unrelated, stores.schedules.get(unrelated.id))
    }

    @Test fun topicCardsComeBackBesideWhatIsHereAndALostLineIsReported() {
        val world = World()
        fun note(title: String) = ThreadLedger.Note(null, title, listOf(ThreadLedger.Kind.GOAL to "goal of $title"))
        val here = world.extras.topics.keep(note("here"), "", "c1", 1)!!
        val copy = ThreadLedger(f("other-topics.json")).also { it.keep(note("copied"), "", "c2", 2) }.all()
        val extras = JSONObject().put("v", 1).put("topics", ThreadLedger.encode(copy))
        val input = MemoryRestoreInput.parse(JSONObject().put("format", "eagle-memory").put("version", 1)
            .put(BackupExtras.FIELD, extras).toString())
        val baseline = MemoryRestoreVerification.Baseline.capture(world.actual())
        BackupExtras.restore(world.extras, requireNotNull(input.extras))
        fun check() = MemoryRestoreVerification.verify(input, MemoryRestoreVerification.Actual(world.facts,
            world.summaries,
            world.sessions, emptyList(), world.notes, world.extras), baseline).missing
        assertEquals(emptyList<String>(), check())
        assertEquals(setOf("here", "copied"), world.extras.topics.all().map { it.title }.toSet())
        world.extras.topics.delete(here.id)
        assertEquals(listOf("topic cards (1)"), check())
        assertEquals(copy.map { it.id }, BackupExtras.parse(BackupExtras.export(world.extras))!!.topics.map { it.id })
    }

    @Test fun promiseChangedAfterExtrasRestoreIsRejectedByFinalVerification() {
        val world = World()
        val promise = PromiseRecord("c2-review-fixture", PromiseKind.OWED_BY_OWNER,
            "Fixture", "fixture@example.invalid", "I will send the notes.", null,
            "fixture-thread", "fixture-message", "I will send the notes.", 1L, needsReview = true)
        val extras = JSONObject().put("v", 1).put("promises", PromiseStore.encode(listOf(promise)))
        val input = MemoryRestoreInput.parse(JSONObject().put("format", "eagle-memory").put("version", 1)
            .put(BackupExtras.FIELD, extras).toString())
        val baselineFile = f("p11-review-baseline.enc")
        MemoryRestoreVerification.Baseline.write(baselineFile,
            MemoryRestoreVerification.Baseline.capture(world.actual(), capturePromises = true))
        BackupExtras.restore(world.extras, requireNotNull(input.extras))
        assertEquals(listOf(promise), BackupExtras.Stores.of(root, world.settings).promises.load())
        val reopenedStores = BackupExtras.Stores.of(root, world.settings)
        val baseline = requireNotNull(MemoryRestoreVerification.Baseline.read(baselineFile))
        val withoutNotes = MemoryRestoreVerification.Actual(world.facts, world.summaries, world.sessions,
            emptyList(), null, reopenedStores)
        assertTrue(MemoryRestoreVerification.verify(input, withoutNotes, baseline).missing.any {
            it.startsWith("explicit notes") })
        val reopened = MemoryRestoreVerification.Actual(world.facts, world.summaries, world.sessions,
            emptyList(), world.notes, reopenedStores)
        assertEquals(emptyList<String>(), MemoryRestoreVerification.verify(input, reopened, baseline).missing)
        assertTrue(world.extras.promises.setStatus(promise.id, PromiseStatus.DISMISSED))
        val result = MemoryRestoreVerification.verify(input, reopened, baseline)
        assertTrue(result.missing.any { it.startsWith("promises") })
    }

    @Test fun verificationChecksContentAndKeepsLegitimateLocalRecords() {
        val input = MemoryRestoreInput.parse(backup)
        val w = localState()
        val baseline = MemoryRestoreVerification.Baseline.capture(w.actual())
        merge(w, input)
        val ok = MemoryRestoreVerification.verify(input, w.actual(), baseline)
        assertEquals(emptyList<String>(), ok.missing)
        // restored: newer fact, new fact, longer summary, message, new note, new usage day;
        // kept local: newer local fact, tie summary, local note with the same id, existing usage day.
        assertEquals(6, ok.restored); assertEquals(4, ok.preserved)
        assertEquals("the local, newer fact was not overwritten", "local newer text",
            w.facts.all().first { it.id == "kept" }.text)
        assertEquals("Beirut", w.notes.active.first { it.id == "n-local" }.value)
        assertEquals(1L, w.extras.usage.day(day)!!.calls)
    }

    @Test fun aMatchingIdentifierWithOtherContentIsReportedMissing() {
        val input = MemoryRestoreInput.parse(backup)
        val w = localState()
        val baseline = MemoryRestoreVerification.Baseline.capture(w.actual())
        merge(w, input)
        // Same identifiers, wrong content: a restored fact, a restored note, a restored day, a restored summary.
        w.facts.update("fresh", "something else", source = "test")
        w.notes = SovereignMemory.Snapshot(w.notes.active.map { if (it.id == "n-new") it.copy(value = "dog") else it },
            emptyList())
        w.extras.usage.add(day2, UsageLedger.Day(1, 0, 0, 0))
        w.summaries.put("more", JSONObject().put("covered", 8).put("text", "different text"))
        // And a kept local record that changed since the baseline.
        w.notes = SovereignMemory.Snapshot(w.notes.active.map {
            if (it.id == "n-local") it.copy(value = "Tyre") else it }, emptyList())
        val bad = MemoryRestoreVerification.verify(input, w.actual(), baseline).missing
        listOf("facts", "explicit notes (2)", "usage days", "summaries").forEach { s ->
            assertTrue("$s in $bad", bad.any { it.startsWith(s) }) }
    }

    @Test fun theBaselineIsSealedAndRoundTrips() {
        val w = localState()
        val file = f("memory-restore-baseline")
        MemoryRestoreVerification.Baseline.write(file, MemoryRestoreVerification.Baseline.capture(w.actual()))
        val bytes = file.readBytes()
        assertTrue(MemoryCrypto.isSealed(bytes))
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("local newer text"))
        val back = MemoryRestoreVerification.Baseline.read(file)!!
        assertTrue(back.has("facts", "kept")); assertTrue(back.has("notes", "n-local"))
        assertNull(MemoryRestoreVerification.Baseline.read(f("absent")))
    }

    // ---- C2-AUD-01: the checkpoint stays until verified commit ----------------------------------------------

    @Test fun theCheckpointStaysUntilCommitAndAnUnverifiedRestoreIsReappliedWholly() = runBlocking {
        val marker = f("progress")
        val bytes = "backup".toByteArray()
        val runs = mutableListOf<Int>()
        val stages = (0..3).map { i -> suspend { runs += i; Unit } }
        MemoryRestoreJournal(marker, 4).applyStages(bytes, stages)
        assertTrue("still pending after the last write", MemoryRestoreJournal(marker, 4).pending())
        assertEquals(4, MemoryRestoreJournal(marker, 4).nextStage(bytes))
        // Verification failed: selecting the same file re-applies every stage.
        MemoryRestoreJournal(marker, 4).rewind(bytes)
        runs.clear()
        assertTrue(MemoryRestoreJournal(marker, 4).applyStages(bytes, stages))
        assertEquals(listOf(0, 1, 2, 3), runs)
        assertTrue(MemoryRestoreJournal(marker, 4).pending())
        MemoryRestoreJournal(marker, 4).commit()
        assertFalse(MemoryRestoreJournal(marker, 4).pending())
        // Only a completed, unverified restore is rewound.
        val failing = listOf<suspend () -> Unit>({ runs += 9 }, { error("stop") }, {}, {})
        assertTrue(runCatching { MemoryRestoreJournal(marker, 4).applyStages(bytes, failing) }.isFailure)
        assertTrue(runCatching { MemoryRestoreJournal(marker, 4).rewind(bytes) }.isFailure)
    }

    @Test fun nothingElseIsWrittenOverAPendingRestore() {
        SecureJson.restoreHeld = true
        assertTrue(damaged { SecureJson.write(f("projects.json"), "[]") })
        // the restore itself may
        VaultInstaller.underOwnerRestore(decides = false) { SecureJson.write(f("projects.json"), "[]") }
        assertTrue(vault.load("projects.json") != null)
        SecureJson.restoreHeld = false
        SecureJson.write(f("usage.json"), "{}")
    }

    // ---- C2-AUD-03: strict structure -----------------------------------------------------------------------

    private fun base(edit: JSONObject.() -> Unit) = JSONObject(backup).apply(edit).toString()

    @Test fun presentButMalformedSectionsAreRejectedAndLegacyAbsenceIsNot() {
        val bad = listOf(
            "facts as an object" to base { put("facts", JSONObject()) },
            "fact time as text" to base { getJSONArray("facts").getJSONObject(0).put("updated", "9") },
            "fact kind unknown" to base { getJSONArray("facts").getJSONObject(0).put("kind", "SECRET") },
            "fractional summary count" to base { getJSONObject("summaries").getJSONObject("tie").put("covered", 4.5) },
            "message time as text" to base {
            getJSONArray("sessions").getJSONObject(0).getJSONArray("messages").getJSONObject(0).put("timestamp", "5") },
            "messages missing" to base { getJSONArray("sessions").getJSONObject(0).remove("messages") },
            "conversation time fractional" to base { getJSONArray("sessions").getJSONObject(0).put("updatedAt", 5.5) },
            "project stage unknown" to base { put("projects",
            org.json.JSONArray().put(JSONObject().put("id", "p").put("stage", "BOGUS"))) },
            "note time fractional" to base {
            getJSONObject("explicit_notes").getJSONArray("active").getJSONObject(0).put("timestamp", 1.5) },
            "usage count fractional" to base {
            getJSONObject("extras").getJSONObject("usage").getJSONObject("2026-12-01").put("calls", 1.5) },
            "usage as a list" to base { getJSONObject("extras").put("usage", org.json.JSONArray()) },
            "sources as an object" to base { getJSONObject("extras").put("sources", JSONObject()) },
            "source status as text" to base { getJSONObject("extras").put("sources",
            org.json.JSONArray().put(JSONObject().put("sourceId", "a")
                .put("url", "https://x.example").put("contentHash", "0".repeat(64)).put("fetchedAt", 1).put("httpCode",
                    "200").put("contentLength", 1))) },
            "decision not text" to base { getJSONObject("extras").put("decisions", JSONObject().put("p", 1)) },
            "extras version missing" to base { getJSONObject("extras").remove("v") },
            "unreadable mark not a flag" to base { getJSONObject("extras").put("sources_unreadable", "yes") },
            "export time negative" to base { put("exported", -1) }
        )
        bad.forEach { (what, json) ->
            assertTrue("$what must be rejected", runCatching { MemoryRestoreInput.parse(json) }.isFailure)
        }
        // A legacy backup that simply lacks sections is accepted and those sections are named as absent.
        val legacy = MemoryRestoreInput.parse("""{"format":"eagle-memory","version":1,"exported":1,"facts":[]}""")
        assertEquals(listOf("explicit notes", "usage, sources, improvement records and settings"),
            MemoryRestoreVerification.notInBackup(legacy))
        // The valid fixture itself passes.
        MemoryRestoreInput.parse(backup)
    }

    // ---- C2-AUD-02 boundary: a baselined checkpoint is never verified without its baseline ----------------

    @Test fun aBaselinedCheckpointSaysSoAndALegacyOneDoesNot() = runBlocking {
        val bytes = "backup".toByteArray()
        val fp = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val marker = f("progress")
        val stop = listOf<suspend () -> Unit>({}, { error("stop") }, {}, {})
        assertTrue(runCatching { MemoryRestoreJournal(marker, 4, baselined = true).applyStages(bytes, stop) }.isFailure)
        assertEquals("EAGLE-RESTORE-1B $fp 1", marker.readText())
        assertTrue(MemoryRestoreJournal(marker, 4, baselined = true).baselinedRecord())
        // A legacy checkpoint (written before baselines existed) is recognised as legacy and resumes as legacy.
        marker.writeText("EAGLE-RESTORE-1 $fp 1")
        assertFalse(MemoryRestoreJournal(marker, 4, baselined = true).baselinedRecord())
        val legacy = MemoryRestoreJournal(marker, 4, baselined = false)
        assertEquals(1, legacy.nextStage(bytes))
        legacy.applyStages(bytes, listOf({}, {}, {}, {}))
        assertEquals("EAGLE-RESTORE-1 $fp 4", marker.readText())
        // An unreadable checkpoint is never taken for a legacy one.
        marker.writeText("EAGLE-RESTORE-1X $fp 1")
        assertTrue(damaged { MemoryRestoreJournal(marker, 4, baselined = true).baselinedRecord() })
    }

    @Test fun watchesComeBackAtRestBesideWhatIsHereAndALostOneIsReported() {
        val world = World()
        val here = world.extras.watches.add("here", "", 60, 0, 1)
        val copy = listOf(org.ecangi.agent.iaaa.watch.Watch("far", "gold", on = true))
        val extras = JSONObject().put("v", 1).put("watches", org.json.JSONArray(
            org.ecangi.agent.iaaa.watch.WatchCodec.encode(copy)))
        val input = MemoryRestoreInput.parse(JSONObject().put("format", "eagle-memory").put("version", 1)
            .put(BackupExtras.FIELD, extras).toString())
        val baseline = MemoryRestoreVerification.Baseline.capture(world.actual())
        BackupExtras.restore(world.extras, requireNotNull(input.extras))
        fun check() = MemoryRestoreVerification.verify(input, MemoryRestoreVerification.Actual(world.facts,
            world.summaries,
            world.sessions, emptyList(), world.notes, world.extras), baseline).missing
        assertEquals(emptyList<String>(), check())
        assertEquals(false, world.extras.watches.get("far")?.on)
        world.extras.watches.remove(here.id)
        assertEquals(listOf("watches (1)"), check())
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            BackupExtras.parse(JSONObject().put("v", 1)
            .put("watches", org.json.JSONArray(org.ecangi.agent.iaaa.watch.WatchCodec.encode(copy + copy)))) }
    }
}
