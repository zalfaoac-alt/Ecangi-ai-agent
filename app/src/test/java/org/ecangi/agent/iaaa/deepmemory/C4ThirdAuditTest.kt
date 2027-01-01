package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.json.JSONArray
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

/** C4 third independent audit: authority and provenance transitions, delayed extraction, deletion through restore,
 * metadata. */
class C4ThirdAuditTest {
    private lateinit var dir: File
    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Before fun setUp() { dir = Files.createTempDirectory("c4-third").toFile(); DeviceKey.override = { key } }
    @After fun tearDown() { DeviceKey.override = null; dir.deleteRecursively() }

    private fun store() = FactStore(File(dir, "deepmemory/facts.json"))
    private val P = FactStore.Status.PROVISIONAL
    private val C = FactStore.Status.CONFIRMED

    // ---- 3. Knowledge authority and contamination prevention --------------------------------------------------------

    @Test fun anInferenceConfirmedByTheOwnerBecomesHisConfirmedFact() {
        val s = store()
        val inferred = s.add("Works from his phone", FactStore.Kind.FACT, source = "model", status = P)!!
        val confirmed = s.add("Works from his phone", FactStore.Kind.FACT, source = "owner", status = C)!!
        assertEquals(inferred.id, confirmed.id)
        assertEquals(C, s.all().single().status)
        assertEquals("owner", s.all().single().source)
    }

    @Test fun aRepeatedInferenceIsNeverPromoted() {
        val s = store()
        s.add("Likes tea", FactStore.Kind.FACT, source = "model", status = P)
        s.add("Likes tea", FactStore.Kind.FACT, source = "model", status = P)
        s.add("Likes tea", FactStore.Kind.FACT, source = "model", status = P)
        assertEquals(P, s.all().single().status)
        assertEquals("model", s.all().single().source)
    }

    @Test fun derivedKnowledgeStatedIndependentlyByTheOwnerOutlivesItsNote() {
        val s = store()
        s.add("Lives in Beirut", FactStore.Kind.FACT, source = "notes", status = C, origin = "note:n1")
        assertTrue("without the note, the derived fact is gone",
            DeepMemory.withoutOrphans(s.all(), emptySet()).isEmpty())
        s.add("Lives in Beirut", FactStore.Kind.FACT, source = "owner", status = C)
        val f = s.all().single()
        assertEquals("", f.origin)
        assertEquals("his own statement stays after the note is deleted", listOf(f.id),
            DeepMemory.withoutOrphans(s.all(), emptySet()).map { it.id })
    }

    @Test fun theOwnersCorrectionOfADerivedRecordIsHisOwn() {
        val s = store()
        val f = s.add("Lives in Beirut", FactStore.Kind.FACT, source = "notes", status = C, origin = "note:n1")!!
        val fixed = s.update(f.id, "Lives in Jounieh", source = "owner", byOwner = true)!!
        assertEquals("", fixed.origin)
        assertEquals(listOf("Lives in Beirut"), fixed.history.map { it.text })
        assertEquals(1, DeepMemory.withoutOrphans(s.all(), emptySet()).size)
    }

    @Test fun deletingTheSoleSupportingNoteRemovesOnlyWhatDependedOnIt() {
        val s = store()
        s.add("Has a cat", FactStore.Kind.FACT, source = "notes", status = C, origin = "note:n1")
        s.add("Has a dog", FactStore.Kind.FACT, source = "owner", status = C)
        assertEquals(listOf("Has a dog"), DeepMemory.withoutOrphans(s.all(), emptySet()).map { it.text })
        assertEquals(2, DeepMemory.withoutOrphans(s.all(), setOf("n1")).size)
    }

    @Test fun theOwnersSlotWordsConfirmAProvisionalCopyOfTheSameWords() {
        val s = store()
        s.add("Speaks French", FactStore.Kind.FACT, source = "model", status = P)
        val slot = s.upsertSlot("language", "Speaks French", FactStore.Kind.FACT)!!
        assertEquals(C, slot.status)
        assertEquals("owner", slot.source)
        assertEquals("language", s.all().single().slot)
    }

    // ---- 6. A delayed model result never reverses a later deletion, restore or correction ---------------------------

    @Test fun aDelayedExtractionDoesNotUndoADeletionOrACorrection() {
        val s = store()
        val a = s.add("Plans a trip to Paris", FactStore.Kind.FACT, source = "model", status = P)!!
        val b = s.add("Studies piano", FactStore.Kind.FACT, source = "model", status = P)!!
        val seen = mapOf(a.id to a.updated, b.id to b.updated)
        // While the request is out: he deletes one and corrects the other.
        s.trash(a.id, now = a.updated + 10)
        s.update(b.id, "Studies guitar", source = "owner", now = b.updated + 10, byOwner = true)
        val applied = FactExtractor.apply(s, listOf(
            FactExtractor.Op.Update(a.id, "Plans a trip to Rome"),
            FactExtractor.Op.Update(b.id, "Studies violin"),
            FactExtractor.Op.Add("Plans a trip to Paris", FactStore.Kind.FACT)), seen)
        assertTrue(applied.isEmpty())
        assertTrue(s.all(includeTrashed = true).first { it.id == a.id }.trashed)
        assertEquals("Studies guitar", s.all().first { it.id == b.id }.text)
        assertEquals(1, s.all().size)
    }

    @Test fun anUnchangedRecordStillTakesTheDelayedResult() {
        val s = store()
        val a = s.add("Plans a trip to Paris", FactStore.Kind.FACT, source = "model", status = P)!!
        FactExtractor.apply(s, listOf(FactExtractor.Op.Update(a.id, "Plans a trip to Rome")), mapOf(a.id to a.updated))
        assertEquals("Plans a trip to Rome", s.all().single().text)
    }

    // ---- 4. Permanent deletion through the full restore path, verification and reopening ----------------------------

    private fun memory() = SovereignMemory(MemoryStore(File(dir, "notes.json")), MemoryStore(File(dir, "trash.json")))
    private fun actual(facts: FactStore, notes: SovereignMemory.Snapshot) =
        MemoryRestoreVerification.Actual(facts, JSONObject(), emptyList(), emptyList(), notes, null)
    private fun input(notes: SovereignMemory.Snapshot, facts: JSONArray = JSONArray()) =
        MemoryRestoreInput(facts, JSONObject(), emptyList(), JSONArray(),
        ExplicitMemoryBackup.decode(ExplicitMemoryBackup.encode(notes)))

    @Test fun anOlderBackupRestoresValidNotesExcludesTheDeletedOneAndVerifies() = runBlocking {
        val m = memory()
        val deleted = m.remember("old address", "Hamra street")
        val snap = m.snapshotForBackup()
        // The older backup: the note deleted later, and an unrelated valid note this phone does not have.
        val valid = SovereignMemory.Entry(java.util.UUID.randomUUID().toString(), "pet", "cat", 7)
        val older = SovereignMemory.Snapshot(snap.active + valid, snap.trash)
        assertTrue(m.forget(deleted.id)); assertEquals(1, m.emptyTrash())
        val restoring = input(older)
        val facts = store()
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(facts, m.snapshotForBackup()))
        m.mergeBackup(restoring.explicit!!)
        val result = MemoryRestoreVerification.verify(restoring, actual(facts, m.snapshotForBackup()), baseline)
        assertEquals("verification must succeed (the checkpoint then clears)", emptyList<String>(), result.missing)
        assertEquals("the deleted note is a reported intentional exclusion", 1, result.excluded)
        assertEquals("the valid note is restored", 1, result.restored)
        assertTrue(m.recallAll().none { it.id == deleted.id })
        assertTrue(m.recallAll().any { it.id == valid.id && it.value == "cat" })
        // Reopening (a fresh instance over the same files) keeps the decision; an interrupted restore re-verifies the
        // same way.
        val reopened = memory()
        reopened.mergeBackup(restoring.explicit!!)
        assertTrue(reopened.recallAll().none { it.id == deleted.id })
        assertEquals(emptyList<String>(), MemoryRestoreVerification.verify(restoring,
            actual(facts, reopened.snapshotForBackup()), baseline).missing)
    }

    @Test fun aResurrectedDeletedNoteFailsVerification() = runBlocking {
        val m = memory()
        val deleted = m.remember("old address", "Hamra street")
        val older = m.snapshotForBackup()
        m.forget(deleted.id); m.emptyTrash()
        val restoring = input(older)
        val facts = store()
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(facts, m.snapshotForBackup()))
        val tampered = SovereignMemory.Snapshot(older.active, emptyList(), m.snapshotForBackup().deleted)
        assertFalse(MemoryRestoreVerification.verify(restoring, actual(facts, tampered), baseline).missing.isEmpty())
    }

    @Test fun aDeletionTravelsWithANewerBackupToANewPhone() = runBlocking {
        val m = memory()
        val note = m.remember("old address", "Hamra street")
        val older = ExplicitMemoryBackup.encode(m.snapshotForBackup())
        m.forget(note.id); m.emptyTrash()
        val newer = ExplicitMemoryBackup.encode(m.snapshotForBackup())
        assertTrue("ids only, no content", newer.toString().contains(note.id) && !newer.toString().contains("Hamra"))
        // Complete loss of this phone: a new phone restores the newer backup, then the older one.
        val phone = SovereignMemory(MemoryStore(File(dir, "new-notes.json")), MemoryStore(File(dir, "new-trash.json")))
        phone.mergeBackup(ExplicitMemoryBackup.decode(newer))
        phone.mergeBackup(ExplicitMemoryBackup.decode(older))
        assertTrue(phone.recallAll().isEmpty())
    }

    @Test fun aNoteStillOnThisPhoneIsNeverRemovedByABackupsDeletion() = runBlocking {
        val m = memory()
        val note = m.remember("pet", "cat")
        m.mergeBackup(SovereignMemory.Snapshot(emptyList(), emptyList(), setOf(note.id)))
        assertEquals(listOf(note.id), m.recallAll().map { it.id })
    }

    // ---- 5. Governance metadata, not text alone ---------------------------------------------------------------------

    @Test fun aWrongGovernanceFieldIsNotAcceptedBecauseTextAndTimeMatch() {
        val good = FactStore.Fact("f1", "Lives in Beirut", FactStore.Kind.FACT, 1, 5, source = "owner", status = C,
            sensitive = false, slot = "city", origin = "note:n1")
        val backup = JSONArray().put(FactStore.encode(good))
        val empty = SovereignMemory.Snapshot(emptyList(), emptyList())
        val restoring = MemoryRestoreInput(backup, JSONObject(), emptyList(), JSONArray())
        val clean = FactStore(File(dir, "a/facts.json"))
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(clean, empty))
        clean.mergeFrom(backup)
        assertEquals(emptyList<String>(), MemoryRestoreVerification.verify(restoring, actual(clean, empty),
            baseline).missing)
        listOf(good.copy(source = "model"), good.copy(origin = ""), good.copy(slot = ""), good.copy(sensitive = true),
            good.copy(contradicts = "f9")).forEachIndexed { i, wrong ->
            val faulty = FactStore(File(dir, "b$i/facts.json"))
            faulty.mergeFrom(JSONArray().put(FactStore.encode(wrong)))
            assertFalse("field $i", MemoryRestoreVerification.verify(restoring, actual(faulty, empty),
                baseline).missing.isEmpty())
        }
        assertNull(restoring.explicit)
    }

    @Test fun aKeptLocalRecordMustKeepItsGovernanceAndHistory() {
        val local = FactStore.Fact("f1", "Lives in Jounieh", FactStore.Kind.FACT, 1, 10, source = "owner", status = C,
            sensitive = false, slot = "city", origin = "", history = listOf(FactStore.Version("Lives in Beirut", 4)))
        // the backup's older version
        val older = local.copy(text = "Lives in Beirut", updated = 4, history = emptyList())
        val backup = JSONArray().put(FactStore.encode(older))
        val empty = SovereignMemory.Snapshot(emptyList(), emptyList())
        val restoring = MemoryRestoreInput(backup, JSONObject(), emptyList(), JSONArray())
        val here = FactStore(File(dir, "here/facts.json")).also {
            it.mergeFrom(JSONArray().put(FactStore.encode(local))) }
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(here, empty))
        here.mergeFrom(backup)
        assertEquals("kept as it was: verified", emptyList<String>(),
            MemoryRestoreVerification.verify(restoring, actual(here, empty), baseline).missing)
        // Same text, kind, time and status, but a mandatory governance field or his dated history changed: not
        // accepted.
        listOf(local.copy(source = "model"), local.copy(origin = "note:n9"), local.copy(slot = ""),
            local.copy(sensitive = true),
            local.copy(contradicts = "f9"), local.copy(history = emptyList()),
            local.copy(history = listOf(FactStore.Version("Lives in Beirut", 3))))
            .forEachIndexed { i, wrong ->
                val faulty = FactStore(File(dir, "kept$i/facts.json")).also {
                    it.mergeFrom(JSONArray().put(FactStore.encode(wrong))) }
                assertFalse("field $i", MemoryRestoreVerification.verify(restoring, actual(faulty, empty),
                    baseline).missing.isEmpty())
            }
        // A checkpoint written before C4 (no governance digests) is still verified as before.
        val legacy = MemoryRestoreVerification.Baseline(JSONObject(baseline.encode()).apply { remove("factMeta") })
        assertEquals(emptyList<String>(), MemoryRestoreVerification.verify(restoring, actual(here, empty),
            legacy).missing)
    }
}
