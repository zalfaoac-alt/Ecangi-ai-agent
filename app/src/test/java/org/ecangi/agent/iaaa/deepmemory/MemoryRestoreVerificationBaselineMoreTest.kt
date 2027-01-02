package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Content verification against a sealed baseline: restored, preserved, intentionally excluded and missing records. */
class MemoryRestoreVerificationBaselineMoreTest {
    private lateinit var dir: File
    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Before fun setUp() { dir = Files.createTempDirectory("mrv-base").toFile(); DeviceKey.override = { key } }
    @After fun tearDown() { DeviceKey.override = null; dir.deleteRecursively() }

    private fun store() = FactStore(File(dir, "deepmemory/facts.json"))
    private fun emptyNotes() = SovereignMemory.Snapshot(emptyList(), emptyList())

    private fun fact(id: String, text: String, updated: Long) = JSONObject().put("id", id).put("text", text)
        .put("kind", "FACT").put("created", 1).put("updated", updated)

    private fun project(id: String, name: String, updated: Long, entries: JSONArray = JSONArray()) =
        JSONObject().put("id", id).put("name", name).put("objective", "o").put("state", "s").put("stage", "DRAFT")
            .put("status", "ACTIVE").put("entries", entries).put("history", JSONArray()).put("updated", updated)

    private fun decoded(vararg rows: JSONObject) = rows.map { ProjectStore.decode(it) }

    private fun input(
        facts: JSONArray = JSONArray(),
        summaries: JSONObject = JSONObject(),
        sessions: List<ChatSession> = emptyList(),
        projects: JSONArray = JSONArray(),
        explicit: SovereignMemory.Snapshot? = null
    ) = MemoryRestoreInput(facts, summaries, sessions, projects, explicit)

    private fun actual(
        facts: FactStore,
        summaries: JSONObject = JSONObject(),
        sessions: List<ChatSession> = emptyList(),
        projects: List<ProjectStore.Project> = emptyList(),
        notes: SovereignMemory.Snapshot? = emptyNotes()
    ) = MemoryRestoreVerification.Actual(facts, summaries, sessions, projects, notes, null)

    private fun verify(
        i: MemoryRestoreInput,
        a: MemoryRestoreVerification.Actual,
        b: MemoryRestoreVerification.Baseline
    ) = MemoryRestoreVerification.verify(i, a, b)

    private fun summary(covered: Int, text: String) = JSONObject().put("covered", covered).put("text", text)

    @Test fun factsAreRestoredPreservedOrExcludedAndAnIdenticalWordingCountsAsKept() {
        val facts = store()
        facts.mergeFrom(JSONArray().put(fact("L", "likes tea", 10)))
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(facts))
        val rows = JSONArray().put(fact("N", "plays chess", 5)).put(fact("L", "likes tea", 3))
            .put(fact("D", "likes tea", 4)).put(fact("S", "password: hunter22", 6))
        facts.mergeFrom(rows)
        val result = verify(input(facts = rows), actual(facts), baseline)
        assertEquals(emptyList<String>(), result.missing)
        assertEquals(1, result.restored)
        assertEquals(2, result.preserved)
        assertEquals(1, result.excluded)
    }

    @Test fun aFactThatNeverArrivedIsReportedMissing() {
        val facts = store()
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(facts))
        val rows = JSONArray().put(fact("N", "plays chess", 5))
        val result = verify(input(facts = rows), actual(facts), baseline)
        assertEquals(listOf("facts (1)"), result.missing)
        assertEquals(0, result.restored)
    }

    @Test fun aKeptFactWhoseWordingChangedWithoutHistoryIsReportedMissing() {
        val facts = store()
        facts.mergeFrom(JSONArray().put(fact("L", "likes tea", 10)))
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(facts))
        val rows = JSONArray().put(fact("L", "likes coffee", 3))
        val result = verify(input(facts = rows), actual(facts), baseline)
        assertEquals(listOf("facts (1)"), result.missing)
        assertEquals(0, result.preserved)
    }

    @Test fun summariesAreRestoredPreservedMaskedOrMissing() {
        val before = JSONObject().put("b", summary(9, "local b")).put("c", summary(3, "local c"))
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(store(), summaries = before))
        val leaky = "my password: hunter22 for the bank"
        val wanted = JSONObject().put("n", summary(4, "plain new summary")).put("m", summary(6, leaky))
            .put("b", summary(3, "backup b")).put("c", summary(8, "backup c"))
        val after = JSONObject().put("b", summary(9, "local b")).put("c", summary(3, "local c"))
            .put("n", summary(4, "plain new summary")).put("m", summary(6, BackupSecretValues.text(leaky)))
        val result = verify(input(summaries = wanted), actual(store(), summaries = after), baseline)
        assertEquals(listOf("summaries (1)"), result.missing)
        assertEquals(1, result.restored)
        assertEquals(1, result.preserved)
        assertEquals(1, result.excluded)
    }

    @Test fun conversationsAreCheckedByTitleAndByEveryMessage() {
        val m1 = ChatMessage("user", "hi", 1)
        val m2 = ChatMessage("assistant", "yo", 2)
        val lost = ChatMessage("user", "never arrived", 9)
        val baseline = MemoryRestoreVerification.Baseline.capture(
            actual(store(), sessions = listOf(ChatSession("S1", "Old", listOf(m1), 1))))
        val after = listOf(ChatSession("S1", "Old", listOf(m1, m2), 2), ChatSession("S3", "Local", emptyList(), 3))
        val wanted = listOf(ChatSession("S1", "Old", listOf(m1, m2, lost), 9),
            ChatSession("S2", "Gone", emptyList(), 1), ChatSession("S3", "Other", emptyList(), 1))
        val result = verify(input(sessions = wanted), actual(store(), sessions = after), baseline)
        assertEquals(setOf("conversation messages (1)", "conversations (2)"), result.missing.toSet())
        assertEquals(1, result.restored)
        assertEquals(1, result.preserved)
    }

    @Test fun projectsAndTheirEntriesAreComparedByContent() {
        val keep = project("P1", "Alpha", 5)
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(store(), projects = decoded(keep)))
        val entry = JSONObject().put("id", "e9").put("kind", "note").put("text", "z").put("at", 1)
        val wanted = JSONArray().put(project("P1", "Alpha", 3)).put(project("P2", "Beta", 7))
            .put(project("P3", "Gamma", 7)).put(project("P4", "Right", 7))
            .put(project("P5", "Five", 7, JSONArray().put(entry)))
        val after = decoded(keep, project("P2", "Beta", 7), project("P4", "Wrong", 7), project("P5", "Five", 7))
        val result = verify(input(projects = wanted), actual(store(), projects = after), baseline)
        assertEquals(setOf("projects (2)", "project entries (1)"), result.missing.toSet())
        assertEquals(2, result.restored)
        assertEquals(1, result.preserved)
    }

    @Test fun explicitNotesAreRestoredPreservedExcludedOrMissing() {
        val city = SovereignMemory.Entry("n1", "city", "Beirut", 1)
        val pet = SovereignMemory.Entry("n2", "pet", "cat", 2)
        val kept = SovereignMemory.Entry("n6", "tool", "saw", 6)
        val before = SovereignMemory.Snapshot(listOf(city), emptyList(), setOf("gone"))
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(store(), notes = before))
        val wanted = SovereignMemory.Snapshot(
            listOf(city, pet, SovereignMemory.Entry("n3", "password", "hunter22", 3),
                SovereignMemory.Entry("gone", "x", "y", 4), SovereignMemory.Entry("n5", "lost", "note", 5)),
            listOf(kept), setOf("d1", "d2", "n1"))
        val after = SovereignMemory.Snapshot(listOf(city, pet), listOf(kept), setOf("gone", "d1"))
        val result = verify(input(explicit = wanted), actual(store(), notes = after), baseline)
        assertEquals(listOf("explicit notes (2)"), result.missing)
        assertEquals(2, result.restored)
        assertEquals(2, result.preserved)
        assertEquals(3, result.excluded)
    }

    @Test fun unreadableNotesAreReportedAsAnUnreadableSection() {
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(store(), notes = null))
        val wanted = SovereignMemory.Snapshot(listOf(SovereignMemory.Entry("n1", "city", "Beirut", 1)), emptyList())
        val result = verify(input(explicit = wanted), actual(store(), notes = null), baseline)
        assertEquals(listOf("explicit notes unreadable (1)"), result.missing)
    }

    @Test fun baselineAccessorsExposeCapturedDigestsOnly() {
        val facts = store()
        facts.mergeFrom(JSONArray().put(fact("L", "likes tea", 10)))
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(facts))
        assertEquals(true, baseline.has("facts", "L"))
        assertEquals(false, baseline.has("facts", "other"))
        assertEquals(null, baseline.get("facts", "other"))
        assertEquals(true, baseline.get("facts", "L")!!.endsWith(":10"))
        assertEquals(0, baseline.map("absent-section").length())
        assertEquals(false, baseline.encode().contains("likes tea"))
    }

    /** ACT-R01: a restore that takes the later words and keeps his closing is whole; one that lost a decision is not.
     * */
    @Test fun aProjectJoinedFieldByFieldIsWholeAndALostDecisionIsNot() {
        fun project(state: String, status: String, action: String, updated: Long, statusAt: Long, actionAt: Long) =
            JSONObject("""{"id":"p","name":"n","objective":"o","state":"$state","stage":"DRAFT","status":"$status","updated":$updated,
                "state_at":$updated,"status_at":$statusAt,"entries":[{"id":"e","kind":"action","text":"t","at":1,"state":"$action","state_at":$actionAt}]}""")
        val mine = decoded(project("old words", "CLOSED", "VERIFIED", 3, 3, 3))
        val wanted = project("new words", "ACTIVE", "PLANNED", 5, 0, 0)
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(store(), projects = mine))
        fun missing(after: JSONObject) = verify(input(projects = JSONArray().put(wanted)),
            actual(store(), projects = decoded(after)), baseline).missing
        assertEquals(emptyList<String>(), missing(ProjectStore.encode(
            org.ecangi.agent.iaaa.projects.ProjectMerge.of(mine.single(), decoded(wanted).single()))))
        assertEquals("his closing and the proof are gone", setOf("projects (1)", "project entries (1)"),
            missing(wanted).toSet())
        assertEquals("words of neither side", listOf("projects (1)"),
            missing(project("other words", "CLOSED", "VERIFIED", 5, 3, 3)).filter { it.startsWith("projects") })
    }
    @Test fun digestMustBindNoteKeyAndValueSeparatelyEvenWithSeparatorInUserText() {
        val original = SovereignMemory.Entry("fixture", "alpha\u0001beta", "gamma", 1)
        val altered = original.copy(key = "alpha", value = "beta\u0001gamma")
        val wanted = SovereignMemory.Snapshot(listOf(original), emptyList())
        val different = SovereignMemory.Snapshot(listOf(altered), emptyList())
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(store()))
        val result = verify(input(explicit = wanted), actual(store(), notes = different), baseline)
        assertEquals(listOf("explicit notes (1)"), result.missing)
        assertEquals(0, result.restored)
    }

    @Test fun legacySealedBaselineCanPreserveOrdinaryNotesButCannotCertifyAmbiguousOnes() {
        fun prior(note: SovereignMemory.Entry): MemoryRestoreVerification.Baseline {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(listOf(note.key, note.value, note.timestamp).joinToString("\u0001").toByteArray())
                .joinToString("") { "%02x".format(it) }
            val old = MemoryRestoreVerification.Baseline.capture(actual(store())).o
                .apply { remove(RestoreDigests.VERSION_FIELD) }
                .put("notes", JSONObject().put(note.id, "a" + digest))
            return MemoryRestoreVerification.Baseline(old)
        }
        val ordinary = SovereignMemory.Entry("fixture", "alpha", "beta", 1)
        val wanted = SovereignMemory.Snapshot(listOf(ordinary), emptyList())
        val good = verify(input(explicit = wanted), actual(store(), notes = wanted), prior(ordinary))
        assertEquals(emptyList<String>(), good.missing)
        assertEquals(1, good.preserved)
        val ambiguous = ordinary.copy(value = "beta\u0001gamma")
        val ambiguousInput = SovereignMemory.Snapshot(listOf(ambiguous), emptyList())
        val bad = verify(input(explicit = ambiguousInput), actual(store(), notes = ambiguousInput), prior(ambiguous))
        assertEquals(listOf("explicit notes legacy digest ambiguous (1)"), bad.missing)
        assertEquals(0, bad.preserved)
    }

    @Test fun aLocalOnlySummaryCannotDisappearDuringRestoreOfAnUnrelatedBackup() {
        val before = JSONObject().put("local", summary(3, "synthetic local summary"))
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(store(), summaries = before))
        val result = verify(input(), actual(store()), baseline)
        assertEquals(listOf("summaries (1)"), result.missing)
    }

    @Test fun aLocalOnlyNoteCannotDisappearEvenWhenBackupOmitsExplicitNotes() {
        val note = SovereignMemory.Entry("local", "fixture", "keep", 1)
        val before = SovereignMemory.Snapshot(listOf(note), emptyList())
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(store(), notes = before))
        val result = verify(input(), actual(store()), baseline)
        assertEquals(listOf("explicit notes (1)"), result.missing)
    }

    @Test fun anUnrelatedBackupCannotCertifyLossOfALocalProject() {
        val local = project("local", "Fixture project", 2)
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(store(), projects = decoded(local)))
        val result = verify(input(), actual(store()), baseline)
        assertEquals(listOf("projects (1)"), result.missing)
    }

    @Test fun mergedProjectCannotDropAnEntryFoundOnlyInTheSealedLocalBaseline() {
        val entry = JSONObject().put("id", "local-entry").put("kind", "note").put("text", "keep").put("at", 1)
        val local = project("P1", "Fixture", 2, JSONArray().put(entry))
        val incoming = project("P1", "Fixture", 2)
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(store(), projects = decoded(local)))
        val result = verify(input(projects = JSONArray().put(incoming)), actual(store(), projects = decoded(incoming)),
            baseline)
        assertEquals(listOf("project entries (1)"), result.missing)
    }

    @Test fun importingANewNoteCannotCertifyTheLossOfADifferentLocalNote() {
        val local = SovereignMemory.Entry("local", "fixture local", "keep", 1)
        val incoming = SovereignMemory.Entry("incoming", "new fixture", "add", 2)
        val prior = SovereignMemory.Snapshot(listOf(local), emptyList())
        val wanted = SovereignMemory.Snapshot(listOf(incoming), emptyList())
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(store(), notes = prior))
        val good = verify(input(explicit = wanted), actual(store(),
            notes = SovereignMemory.Snapshot(listOf(local, incoming), emptyList())), baseline)
        assertEquals(emptyList<String>(), good.missing)
        val bad = verify(input(explicit = wanted), actual(store(), notes = wanted), baseline)
        assertEquals(listOf("explicit notes (1)"), bad.missing)
    }

}
