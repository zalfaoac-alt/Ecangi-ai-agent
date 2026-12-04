package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONArray
import org.json.JSONObject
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
        val shared = phoneA.add("هاتفه Realme C67", FactStore.Kind.FACT, now = 1)!!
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
        val arr = other.toJson().put(org.json.JSONObject().put("id", "x").put("text", "كلمة السر: abc12345").put("kind", "FACT"))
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
        assertTrue(s.confirm(doubt.id, now = 3))                                          // he confirms on the memory screen
        val now = s.all().first { it.id == first.id }
        assertEquals("يسكن في زوق مصبح", now.text); assertEquals("يسكن في بيروت", now.history.single().text)
        assertEquals(FactStore.Status.SUPERSEDED, s.all().first { it.id == doubt.id }.status)
    }

    @Test fun olderFilesStillOpen() {
        val f = java.io.File(tmp.root, "old.json").apply { writeText("""[{"id":"a","text":"قديم","kind":"FACT","created":1,"updated":1}]""") }
        val s = FactStore(f)
        assertEquals("قديم", s.all().single().text); assertEquals(FactStore.Status.CONFIRMED, s.all().single().status)
    }

    @Test fun repeatingTheSameDifferentValueKeepsOneDoubt() {
        val s = store()
        s.upsertSlot("residence", "يسكن في بيروت", FactStore.Kind.PROFILE, now = 1)
        repeat(3) { s.upsertSlot("residence", "يسكن في جونيه", FactStore.Kind.PROFILE, now = 2L + it) }
        assertEquals(1, s.all().count { it.status == FactStore.Status.CONTRADICTED })
    }

    @Test fun newSlotWritesOneSnapshotWithoutAnUnslottedIntermediate() {
        val file = File(tmp.root, "slot.json")
        val s = FactStore(file)
        val seed = s.add("Known profile fact", FactStore.Kind.PROFILE)!!
        val slot = s.upsertSlot("residence", "Lives in a test city", FactStore.Kind.PROFILE)!!
        val prior = JSONObject(SecureJson.decode(File(file.path + ".prev").readBytes())).getJSONArray("facts")
        assertEquals(listOf(seed), (0 until prior.length()).map { FactStore.decode(prior.getJSONObject(it)) })
        assertEquals("residence", FactStore(file).all().single { it.id == slot.id }.slot)
    }

    @Test fun diskWriteFailureKeepsLastCommittedFactsForReadsAndRetries() {
        val file = File(tmp.root, "facts.json")
        val s = FactStore(file)
        val fact = s.add("Original test phrase", FactStore.Kind.FACT, now = 1)!!
        val before = file.readBytes()
        val original = File(tmp.root, "original-fixture")
        java.nio.file.Files.move(file.toPath(), original.toPath())
        assertTrue(file.mkdir())
        val block = File(file, "not-a-data-file").apply { writeText("blocked") }
        try {
            assertNull(s.update(fact.id, "Unsaved correction", now = 2))
            assertNull(s.add("Unsaved new fact", FactStore.Kind.FACT))
            assertFalse(s.trash(fact.id, now = 3))
            val incoming = JSONArray().put(FactStore.encode(fact.copy(text = "Unsaved merge", updated = 4)))
            assertThrows(SecureJson.Damaged::class.java) { s.mergeFrom(incoming) }
            assertEquals("blocked", block.readText())
            assertArrayEquals(before, original.readBytes())
            assertEquals(listOf(fact), s.all(includeTrashed = true))
            assertEquals(fact, FactStore.decode(s.toJson().getJSONObject(0)))
            assertFalse(s.healthy())
        } finally {
            assertTrue(file.deleteRecursively())
            java.nio.file.Files.move(original.toPath(), file.toPath())
        }
        assertEquals(listOf(fact), FactStore(file).all(includeTrashed = true))
        val fixed = s.update(fact.id, "A durable correction", now = 5)!!
        assertEquals(listOf(FactStore.Version(fact.text, fact.updated)), fixed.history)
        assertEquals(listOf(fixed), FactStore(file).all())
        assertTrue(s.healthy())
    }

    @Test fun failedConfirmationDoesNotClaimSuccessOrSupersedeTheDoubt() {
        val file = File(tmp.root, "confirmation.json")
        val s = FactStore(file)
        val confirmed = s.upsertSlot("residence", "Lives in test city A", FactStore.Kind.PROFILE, now = 1)!!
        val doubt = s.upsertSlot("residence", "Lives in test city B", FactStore.Kind.PROFILE, now = 2)!!
        val original = File(tmp.root, "confirmation-fixture")
        java.nio.file.Files.move(file.toPath(), original.toPath())
        assertTrue(file.mkdir())
        try {
            assertFalse(s.confirm(doubt.id, now = 3))
            assertEquals(listOf(confirmed, doubt), s.all())
            assertEquals(FactStore.Status.CONTRADICTED, s.all().single { it.id == doubt.id }.status)
        } finally {
            assertTrue(file.delete())
            java.nio.file.Files.move(original.toPath(), file.toPath())
        }
        assertEquals(listOf(confirmed, doubt), FactStore(file).all())
        assertTrue(s.confirm(doubt.id, now = 4))
        val persisted = FactStore(file).all()
        assertEquals(doubt.text, persisted.single { it.id == confirmed.id }.text)
        assertEquals(FactStore.Status.SUPERSEDED, persisted.single { it.id == doubt.id }.status)
    }


    @Test fun invalidRowsWrongSchemaAndTrailingDataNeverYieldPartialOrEmptyFacts() {
        val valid = """{"id":"f","text":"Valid row","kind":"FACT","created":1,"updated":1}"""
        val invalid = listOf("[$valid,{}]", "[$valid,$valid]", "[$valid]{}", "[$valid] // comment",
            """{"version":21,"facts":[]}""", """{"version":2,"facts":[$valid]}""",
            "[${valid.replace("\"FACT\"", "4")}]", "[${valid.replace("Valid row", "Valid row\\u0000")},0]")
        invalid.forEachIndexed { index, bytes ->
            val f = File(tmp.root, "invalid-$index.json").apply { writeText(bytes) }
            val s = FactStore(f)
            assertThrows(SecureJson.Damaged::class.java) { s.all() }
            assertThrows(SecureJson.Damaged::class.java) { s.toJson() }
            assertFalse(s.healthy())
            assertFalse(s.recoveredPrevious)
            assertNull(s.add("Must not be written", FactStore.Kind.FACT))
            assertEquals(bytes, f.readText())
        }
    }

    @Test fun verifiedPreviousIsReadOnlyAndBothFilesSurviveRepeatedLoads() {
        val f = File(tmp.root, "recover.json")
        val original = FactStore(f)
        val first = original.add("Earlier verified fact", FactStore.Kind.FACT)!!
        val second = original.add("Later verified fact", FactStore.Kind.FACT)!!
        val current = f.readBytes()
        f.appendText(" {}")
        val corrupt = f.readBytes()
        val prev = File(f.path + ".prev")
        val knownGood = prev.readBytes()
        val s = FactStore(f)
        repeat(2) {
            assertEquals(listOf(first), s.all())
            assertTrue(s.recoveredPrevious)
            assertEquals(f.name, s.damaged)
            assertFalse(s.healthy())
            assertNull(s.add(first.text, first.kind))
            assertNull(s.update(first.id, "Do not overwrite"))
            assertFalse(s.trash(first.id))
            assertThrows(SecureJson.Damaged::class.java) { s.mergeFrom(JSONArray()) }
            assertArrayEquals(corrupt, f.readBytes())
            assertArrayEquals(knownGood, prev.readBytes())
        }
        f.writeBytes(current) // authorized repair simulated in an isolated fixture
        assertEquals(listOf(first, second), s.all())
        assertFalse(s.recoveredPrevious)
        assertTrue(s.healthy())
    }

    @Test fun temporaryKeyFailureCannotSilentlyUseAnOlderPlaintextCopy() {
        val originalOverride = DeviceKey.override
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val f = File(tmp.root, "key-needed.json")
        try {
            DeviceKey.override = { key }
            val first = FactStore(f).add("Encrypted current fact", FactStore.Kind.FACT)!!
            val current = f.readBytes()
            val prev = File(f.path + ".prev").apply {
                writeText("""[{"id":"old","text":"Earlier plaintext","kind":"FACT","created":1,"updated":1}]""")
            }
            val earlier = prev.readBytes()
            DeviceKey.override = { null }
            val s = FactStore(f)
            assertThrows(SecureJson.Damaged::class.java) { s.all() }
            assertFalse(s.recoveredPrevious)
            assertNull(s.add("Do not write", FactStore.Kind.FACT))
            assertArrayEquals(current, f.readBytes())
            assertArrayEquals(earlier, prev.readBytes())
            DeviceKey.override = { key }
            assertEquals(listOf(first), s.all())
        } finally { DeviceKey.override = originalOverride }
    }

    @Test fun warmCacheCannotOverwriteCorruptionDiscoveredBeforeAWrite() {
        val f = File(tmp.root, "after-cache.json")
        val s = FactStore(f)
        val first = s.add("First committed fact", FactStore.Kind.FACT, now = 1)!!
        val second = s.update(first.id, "Latest committed fact", now = 2)!!
        f.appendText(" true")
        val corrupt = f.readBytes()
        val prev = File(f.path + ".prev")
        val knownGood = prev.readBytes()
        assertNull(s.update(first.id, "Must not replace corrupt bytes", now = 3))
        assertFalse(s.healthy())
        assertEquals(listOf(second), s.all())
        assertArrayEquals(corrupt, f.readBytes())
        assertArrayEquals(knownGood, prev.readBytes())
    }

}
