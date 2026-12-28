package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FactStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun store(name: String = "facts.json") = FactStore(File(tmp.root, name))

    @Test fun factsSurviveAReload() {
        val file = File(tmp.root, "f.json")
        FactStore(file).add("يعمل من الهاتف فقط", FactStore.Kind.PROFILE)
        val again = FactStore(file)
        assertEquals(listOf("يعمل من الهاتف فقط"), again.profile().map { it.text })
    }

    @Test fun theSameFactIsNotStoredTwice() {
        val s = store()
        val a = s.add("يتقن ثلاث لغات", FactStore.Kind.FACT)
        val b = s.add("  يتقن ثلاث لغات ", FactStore.Kind.FACT)
        assertEquals(a!!.id, b!!.id)
        assertEquals(1, s.all().size)
    }

    @Test fun secretsAreNeverStored() {
        assertNull(store().add("كلمة السر: 1234abcd", FactStore.Kind.FACT))
    }

    @Test fun aCredentialNamedFactSlotCannotStoreAnOpaqueSecret() {
        val s = store()
        for (slot in listOf("password", "client_secret", "كلمة السر")) {
            assertNull("credential slot: $slot", s.upsertSlot(slot, "SYNTHETIC_PLAIN_VALUE", FactStore.Kind.FACT))
        }
        assertEquals(0, s.all().size)
        assertNotNull(s.upsertSlot("project", "ordinary preference", FactStore.Kind.FACT))
    }

    @Test fun anUpdateKeepsTheOldWording() {
        val s = store()
        val f = s.add("هاتفه Realme C67", FactStore.Kind.FACT, now = 1)!!
        val u = s.update(f.id, "انتقل إلى هاتف جديد بذاكرة 12 غيغابايت", now = 2)!!
        assertEquals("انتقل إلى هاتف جديد بذاكرة 12 غيغابايت", u.text)
        assertEquals(listOf("هاتفه Realme C67"), u.history.map { it.text })
    }

    @Test fun deleteGoesToTheTrashAndCanBeRestored() {
        val s = store()
        val f = s.add("حقيقة", FactStore.Kind.FACT)!!
        s.trash(f.id)
        assertTrue(s.all().isEmpty())
        assertEquals(1, s.all(includeTrashed = true).size)
        s.restore(f.id)
        assertEquals(1, s.all().size)
    }

    @Test fun restoringABackupLosesNothingOnEitherSide() {
        val phoneA = store("a.json")
        val shared = phoneA.add("هاتفه Realme C67", FactStore.Kind.FACT, now = 1, status = FactStore.Status.CONFIRMED)!!
        phoneA.add("يحب القهوة", FactStore.Kind.FACT, now = 1)
        val backup = phoneA.toJson()
        phoneA.update(shared.id, "هاتفه الجديد 12 غيغابايت", now = 5)
        val phoneB = store("b.json")
        phoneB.add("فقط على الهاتف الجديد", FactStore.Kind.FACT, now = 3)
        assertEquals(2, phoneB.mergeFrom(backup))
        assertEquals(1, phoneB.mergeFrom(phoneA.toJson()))
        val merged = phoneB.all().first { it.id == shared.id }
        assertEquals("هاتفه الجديد 12 غيغابايت", merged.text)
        assertTrue(merged.history.any { it.text == "هاتفه Realme C67" })
        assertEquals(3, phoneB.all().size)
    }

    @Test fun aFactTheOwnerTrashedDoesNotComeBackFromAnOlderBackup() {
        val s = store("t.json")
        val f = s.add("حقيقة قديمة", FactStore.Kind.FACT, now = 1)!!
        val backup = s.toJson()
        s.trash(f.id, now = 5)
        s.mergeFrom(backup)
        assertTrue(s.all().isEmpty())
    }

    @Test fun mergeSkipsSecretsAndSameTextUnderAnotherId() {
        val s = store("d.json")
        s.add("يتقن الفرنسية", FactStore.Kind.FACT)
        val other = store("o.json")
        other.add("يتقن الفرنسية", FactStore.Kind.FACT)
        val arr = other.toJson().put(org.json.JSONObject().put("id", "x").put("text", "كلمة السر: abc12345").put("kind",
            "FACT"))
        assertEquals(0, s.mergeFrom(arr))
        assertEquals(1, s.all().size)
    }

    @Test fun aModelGuessNeverOverwritesWhatTheOwnerConfirmed() {
        val s = store()
        val f = s.add("يسكن في زوق مصبح", FactStore.Kind.PROFILE, status = FactStore.Status.CONFIRMED)!!
        val doubt = s.update(f.id, "يسكن في جونيه", source = "model", byOwner = false)!!
        assertEquals(FactStore.Status.CONTRADICTED, doubt.status); assertEquals(f.id, doubt.contradicts)
        assertEquals("يسكن في زوق مصبح", s.all().first { it.id == f.id }.text)
        s.update(f.id, "يسكن في جونيه", source = "owner")   // his correction wins and settles the doubt
        assertEquals("يسكن في جونيه", s.all().first { it.id == f.id }.text)
        assertEquals(FactStore.Status.SUPERSEDED, s.all().first { it.id == doubt.id }.status)
    }

    @Test fun aNewSlotValueWaitsForHisConfirmation() {
        val s = store()
        val first = s.upsertSlot("residence", "يسكن في بيروت", FactStore.Kind.PROFILE, now = 1)!!
        val doubt = s.upsertSlot("residence", "يسكن في زوق مصبح", FactStore.Kind.PROFILE, now = 2)!!
        assertEquals(FactStore.Status.CONTRADICTED, doubt.status)
        assertEquals("يسكن في بيروت", s.all().first { it.id == first.id }.text)       // not replaced by a rule
        // he confirms on the memory screen
        assertTrue(s.confirm(doubt.id, now = 3))
        val now = s.all().first { it.id == first.id }
        assertEquals("يسكن في زوق مصبح", now.text); assertEquals("يسكن في بيروت", now.history.single().text)
        assertEquals(FactStore.Status.SUPERSEDED, s.all().first { it.id == doubt.id }.status)
    }

    @Test fun confirmingCorrectionCannotSucceedWhenDeviceKeyIsUnavailable() {
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val file = File(tmp.root, "facts.json")
        try {
            DeviceKey.override = { key }
            val s = FactStore(file)
            val before = s.upsertSlot("residence", "Fixture city A", FactStore.Kind.PROFILE, now = 1)!!
            val candidate = s.upsertSlot("residence", "Fixture city B", FactStore.Kind.PROFILE, now = 2)!!
            val bytes = file.readBytes()
            DeviceKey.override = { null }
            assertFalse(s.confirm(candidate.id, now = 3))
            assertArrayEquals(bytes, file.readBytes())
            DeviceKey.override = { key }
            val kept = FactStore(file).all()
            assertEquals(FactStore.Status.CONTRADICTED, kept.first { it.id == candidate.id }.status)
            assertEquals(before.text, kept.first { it.id == before.id }.text)
        } finally {
            DeviceKey.override = null
        }
    }

    @Test fun aWriteFailurePreservesTheCommittedViewAndCannotLeakIntoTheNextSave() {
        val file = File(tmp.root, "write-failure.json")
        val store = FactStore(file)
        val old = store.upsertSlot("residence", "Fixture Alpha", FactStore.Kind.PROFILE, now = 1)!!
        val committed = file.readBytes()
        val blockedStagingPath = File(file.path + ".tmp")
        assertTrue(blockedStagingPath.mkdir())
        try {
            assertNull(store.add("Uncommitted new fact", FactStore.Kind.FACT))
            assertNull(store.update(old.id, "Uncommitted correction"))
            assertFalse(store.trash(old.id))
            assertEquals(listOf(old), store.all(includeTrashed = true))
            assertArrayEquals(committed, file.readBytes())
        } finally {
            assertTrue(blockedStagingPath.delete())
        }
        assertNotNull(store.add("Later successful fact", FactStore.Kind.FACT))
        val persisted = FactStore(file).all(includeTrashed = true)
        assertEquals(listOf("Fixture Alpha", "Later successful fact"), persisted.map { it.text })
        assertEquals(old, persisted.first())
    }

    @Test fun olderFilesStillOpen() {
        val f = java.io.File(tmp.root, "old.json").apply { writeText("""[{"id":"a","text":"قديم","kind":"FACT","created":1,"updated":1}]""") }
        val s = FactStore(f)
        assertEquals("قديم", s.all().single().text); assertEquals(FactStore.Status.CONFIRMED, s.all().single().status)
    }

    @Test fun unknownExplicitStatusesNeverBecomeConfirmedWhenLoading() {
        val file = java.io.File(tmp.root, "unknown-local.json").apply {
            writeText("""[{"id":"future","text":"Future state","status":"FUTURE"}, {"id":"null","text":"Null state","status":null}]""")
        }
        val rows = FactStore(file).all()
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.status == FactStore.Status.PROVISIONAL })
    }

    @Test fun versionedFactWithoutStatusIsNotConfirmed() {
        val file = java.io.File(tmp.root, "versioned-unknown.json").apply {
            writeText("""{"version":2,"facts":[{"id":"a","text":"Unproven source","source":"owner"}]}""")
        }
        assertEquals(FactStore.Status.PROVISIONAL, FactStore(file).all().single().status)
    }

    @Test fun restoringFactsDoesNotInferConfirmationFromAnUnknownStatus() {
        val s = store()
        val rows = org.json.JSONArray("""[
            {"id":"a","text":"Missing status","source":"owner"},
            {"id":"b","text":"Invalid type","status":42},
            {"id":"c","text":"Empty status","status":""},
            {"id":"d","text":"Confirmed value","status":"CONFIRMED"},
            {"id":"e","text":"Resolved value","status":"SUPERSEDED"}
        ]""")
        assertEquals(5, s.mergeFrom(rows))
        assertEquals(
            mapOf("a" to FactStore.Status.PROVISIONAL, "b" to FactStore.Status.PROVISIONAL,
                "c" to FactStore.Status.PROVISIONAL, "d" to FactStore.Status.CONFIRMED,
                "e" to FactStore.Status.SUPERSEDED),
            store().all().associate { it.id to it.status }
        )
    }

    @Test fun repeatingTheSameDifferentValueKeepsOneDoubt() {
        val s = store()
        s.upsertSlot("residence", "يسكن في بيروت", FactStore.Kind.PROFILE, now = 1)
        repeat(3) { s.upsertSlot("residence", "يسكن في جونيه", FactStore.Kind.PROFILE, now = 2L + it) }
        assertEquals(1, s.all().count { it.status == FactStore.Status.CONTRADICTED })
    }

    /** PRC-15: deleted for good: no words, no history, and an older backup does not bring them back. */
    @Test fun anErasedFactLeavesNoWordsAndDoesNotReturnFromAnOldBackup() {
        val file = File(tmp.root, "erase.json")
        val s = FactStore(file)
        val gone = s.add("يسكن في زحلة", FactStore.Kind.FACT)!!
        val kept = s.add("يحب القهوة", FactStore.Kind.FACT)!!
        val old = org.json.JSONArray(s.all().map(FactStore::encode))
        assertTrue(s.erase(listOf(gone.id), now = gone.updated + 10))
        assertEquals(listOf(kept.id), s.all().map { it.id })
        assertFalse("زحلة" in FactStore(file).all(includeTrashed = true).joinToString { it.toString() })
        assertEquals(0, s.mergeFrom(old))
        assertEquals(listOf(kept.id), s.all().map { it.id })
        assertNotNull("he may say it again", s.add("يسكن في زحلة", FactStore.Kind.FACT))
        assertEquals(2, s.all().size)
    }
}
