package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.learning.DayPart
import org.ecangi.agent.iaaa.learning.ExperienceInbox
import org.ecangi.agent.iaaa.learning.ExperienceStore
import org.ecangi.agent.iaaa.learning.Observation
import org.ecangi.agent.iaaa.learning.Outcome
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.LocalDate

/** Independent GPT audit: synthetic records only; production remains unchanged. */
class GptRecoveryAdversarialTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun ring() = RecoveryKeyring(object : RecoveryKeyring.Saved {
        private var value: String? = null
        override fun read() = value
        override fun write(text: String) = true.also { value = text }
        override fun earlier() = null
    }, { phoneKey })
    private val phoneKey = KeyWrap.newKey()
    @Before fun setKey() { DeviceKey.override = { phoneKey } }
    @After fun clearKey() { FakePhone.stop() }
    private fun snapshot(time: Long, marker: String) = JSONObject()
        .put("format", "eagle-memory").put("version", 1).put("exported", time)
        .put("facts", JSONArray().put(JSONObject().put("id", "synthetic-f1").put("text", marker)))
        .put("summaries", JSONObject()).put("sessions", JSONArray()).toString()

    @Test fun replayOfAnEarlierObservationDoesNotIncreaseItsRecord() {
        val store = ExperienceStore(File(tmp.root, "learning.json"))
        val d = LocalDate.of(2026, 12, 23)
        val a = Observation(d, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED), "audit-a")
        val b = Observation(d, DayPart.MORNING, mapOf("read_web_page" to Outcome.FAILED), "audit-b")
        store.absorb(listOf(a))
        store.absorb(listOf(b))
        val before = store.load()
        store.absorb(listOf(a))
        assertEquals("replaying a committed record changes neither day nor tools", before.days, store.load().days)
    }

    @Test fun repeatedIdInsideOneBatchIsCountedOnce() {
        val store = ExperienceStore(File(tmp.root, "duplicate.json"))
        val d = LocalDate.of(2026, 12, 23)
        val observation = Observation(d, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED), "audit-dup")
        store.absorb(listOf(observation, observation))
        assertEquals(1, store.load().days.getValue(d).tools.getValue("dial").worked)
        assertEquals(1, store.load().days.getValue(d).parts.getValue(DayPart.NIGHT))
    }

    @Test fun replacementDoesNotLetAnOlderCredentialDecryptFutureRecords() {
        val ring = ring()
        val old = "synthetic old phrase"
        val newer = "synthetic new phrase"
        val other = RecoveryCode.create()
        assertTrue(ring.set(Credential.PASSPHRASE, old.toCharArray()))
        assertTrue(ring.set(Credential.CODE_ONE, other.toCharArray()))
        val first = checkNotNull(ring.state())
        val oldFile = BackupEnvelope.seal(first.key, first.header, snapshot(1, "prior").toByteArray())
        val oldAccess = BackupEnvelope.open(old.toCharArray(), oldFile)
        assertTrue(ring.set(Credential.PASSPHRASE, newer.toCharArray()))
        val second = checkNotNull(ring.state())
        val newFile = BackupEnvelope.seal(second.key, second.header, snapshot(2,
            "future confidential record").toByteArray())
        assertEquals(snapshot(2, "future confidential record"), String(BackupEnvelope.open(newer.toCharArray(),
            newFile).plain))
        assertEquals(snapshot(2, "future confidential record"), String(BackupEnvelope.open(other.toCharArray(),
            newFile).plain))
        assertTrue("the data key obtained with the old credential must not open future content",
            runCatching { BackupEnvelope.openWithKey(oldAccess.key, newFile) }.isFailure)
    }

    @Test fun aLocalThirdPartyFileProviderIsNotProofOfAnOffDeviceCopy() {
        assertFalse(BackupDistance.away("org.example.localfilemanager.documents", "internal:Eagle"))
    }

    @Test fun lostKeyPreparationRejectsAnUnauthenticatedPlaintextFile() {
        val phone = FakePhone(tmp.newFolder("lost"))
        phone.start()
        val local = File(phone.filesDir, "synthetic-memory.json")
        val bytes = MemoryCrypto.seal(phoneKey, "synthetic record".toByteArray())
        local.writeBytes(bytes)
        val lost = DeviceKey::class.java.getDeclaredField("lost").apply { isAccessible = true }
        try {
            // Simulate the already-established loss precondition, without touching a real Keystore.
            DeviceKey.override = { null }
            lost.setBoolean(null, true)
            val result = runCatching {
                LostKeyRecovery.prepare(phone, snapshot(1, "untrusted").toByteArray(), "wrong credential".toCharArray())
            }
            assertTrue("plain JSON does not authenticate any recovery credential", result.isFailure)
            assertArrayEquals(bytes, local.readBytes())
        } finally { FakePhone.stop() }
    }

    @Test fun keyLossArchivesTheInterruptedRestoreCheckpointWithItsBaseline() = runBlocking {
        val files = tmp.newFolder("files")
        val noBackup = tmp.newFolder("no-backup")
        val db = tmp.newFolder("db")
        val progress = File(files, "memory-restore-progress")
        val journal = MemoryRestoreJournal(progress, 4, baselined = true)
        val baseline = File(files, "memory-restore-baseline.enc")
        baseline.writeBytes(MemoryCrypto.seal(phoneKey, "synthetic baseline".toByteArray()))
        val beforeBaseline = baseline.readBytes()
        runCatching { journal.applyStages("old backup".toByteArray(), listOf<suspend () -> Unit>({}, {
            error("interrupt") }, {}, {})) }
        assertTrue(journal.pending())
        val beforeJournal = progress.readBytes()
        LostKeyRecovery.setAside(files, noBackup, db, 19)
        assertArrayEquals(beforeBaseline, File(files, "lost-key-19/files/memory-restore-baseline.enc").readBytes())
        assertFalse("an old checkpoint must not block or skip a fresh recovery under a new key", journal.pending())
        assertArrayEquals(beforeJournal, File(files, "lost-key-19/files/memory-restore-progress").readBytes())
    }

    @Test fun clockRollbackDoesNotOverwriteTheMostRecentlyWrittenGoodRecord() {
        val ring = ring()
        assertTrue(ring.set(Credential.CODE_ONE, RecoveryCode.create().toCharArray()))
        val state = checkNotNull(ring.state())
        val place = object : MemoryBackupSlots.Place {
            val files = mutableMapOf<String, ByteArray>()
            var fail = false
            override val keepsDays = false
            override fun names() = files.keys.toSet()
            override fun read(name: String) = files[name]
            override fun delete(name: String) { files.remove(name) }
            override fun write(name: String, bytes: ByteArray) {
                files[name] = if (fail) bytes.copyOf(10) else bytes
                if (fail) throw IOException("synthetic interrupted write")
            }
        }
        fun save(time: Long, marker: String) = MemoryBackupSlots.save(state.key, state.header,
            MemoryBackupSlots.sealed(state.key, state.header, snapshot(time, marker)), place)
        assertTrue(save(200, "older record"))
        assertTrue(save(100, "newest record after clock correction"))
        place.fail = true
        assertTrue(runCatching { save(101, "interrupted record") }.isFailure)
        val records = place.files.values.mapNotNull { runCatching { String(BackupEnvelope.openWithKey(state.key,
            it)) }.getOrNull() }
        assertTrue("the latest completed record survives a failed write even after a clock rollback",
            snapshot(100, "newest record after clock correction") in records)
    }

    @Test fun cancellationWhileWaitingForRestoreDoesNotPoisonTheNextSave() = runBlocking {
        val gate = MemoryRestoreAccess()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val records = mutableListOf("first")
        val restore = async { gate.exclusive { entered.complete(Unit); release.await() } }
        entered.await()
        val cancelled = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { gate.change({ false },
            Unit) { records.add("cancelled"); Unit } }
        cancelled.cancelAndJoin()
        release.complete(Unit)
        restore.await()
        gate.change({ false }, Unit) { records.add("next"); Unit }
        assertEquals(listOf("first", "next"), records)
    }

    @Test fun pendingObservationIsNotLostFromVerifiedBackup() = runBlocking {
        val phone = FakePhone(tmp.newFolder("pending"))
        phone.start()
        try {
            val day = LocalDate.of(2026, 12, 23)
            val observation = Observation(day, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED), "pending-one")
            val inbox = ExperienceInbox(File(phone.filesDir, ExperienceInbox.FILE_NAME))
            inbox.add(observation)
            assertEquals(listOf(observation), inbox.load())
            val secret = "synthetic pending phrase"
            assertTrue(MemoryBackup.setPassphrase(phone, secret.toCharArray()))
            MemoryBackup.autoBackup(phone, everywhere = true)
            val bytes = checkNotNull(BackupLedger(phone).phone.newest()).readBytes()
            val json = JSONObject(MemoryBackup.openBytes(bytes, secret.toCharArray()))
            val days = json.getJSONObject(BackupExtras.FIELD).getJSONObject("learning").getJSONObject("days")
            assertTrue("a completed pending observation must be counted or carried by the backup",
                days.optJSONObject(day.toString())?.optJSONObject("tools")?.optJSONObject("dial")
                    ?.optInt("worked") == 1 ||
                    json.toString().contains("pending-one"))
        } finally { FakePhone.stop() }
    }

    @Test fun replacementDuringRehearsalCannotVerifyAnUntestedCode() {
        var hook: (() -> Unit)? = null
        val saved = object : RecoveryKeyring.Saved {
            private var value: String? = null
            override fun read(): String? { hook?.invoke(); return value }
            override fun write(text: String) = true.also { value = text }
            override fun earlier() = null
        }
        val ring = RecoveryKeyring(saved) { phoneKey }
        val old = RecoveryCode.create()
        val replacement = RecoveryCode.create()
        assertTrue(ring.set(Credential.CODE_ONE, old.toCharArray()))
        val original = checkNotNull(ring.state())
        val place = PhonePlace(tmp.newFolder("rehearsal"))
        place.write("a.eagle", BackupEnvelope.seal(original.key, original.header, snapshot(1, "record").toByteArray()))
        var reads = 0
        hook = {
            if (++reads == 2) {
                hook = null
                assertTrue(ring.set(Credential.CODE_ONE, replacement.toCharArray()))
            }
        }
        runCatching { RecoveryRehearsal.run(ring, place, old.toCharArray()) }
        hook = null
        val after = checkNotNull(ring.state())
        assertFalse(original.header.slots.single().salt.contentEquals(after.header.slots.single().salt))
        assertFalse("a proof using the old code must not verify its replacement", Credential.CODE_ONE in after.verified)
    }

    @Test fun acceptedUnprefixedRecoveryCodeIsMaskedToo() {
        val fixed = object : java.security.SecureRandom() {
            override fun nextInt(bound: Int): Int = 10
        }
        val bare = RecoveryCode.create(fixed).removePrefix("EAGLE-")
        assertNotNull(RecoveryCode.normalize(bare.toCharArray()))
        assertFalse("a restorable secret must not be left in model-bound text",
            SecretFilter.mask("my code is " + bare).contains(bare))
    }

    @Test fun twoIndependentSameDayObservationsSurviveMerge() {
        val day = LocalDate.of(2026, 12, 23)
        val one = ExperienceStore(File(tmp.root, "one.json"))
        val two = ExperienceStore(File(tmp.root, "two.json"))
        one.absorb(listOf(Observation(day, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED), "one")))
        two.absorb(listOf(Observation(day, DayPart.MORNING, mapOf("read_web_page" to Outcome.WORKED), "two")))
        one.mergeFrom(two.load())
        assertEquals(setOf("dial", "read_web_page"), one.load().days.getValue(day).tools.keys)
    }

    @Test fun malformedRecordCannotBeReportedAsRestorable() {
        val r = ring()
        assertTrue(r.set(Credential.CODE_ONE, RecoveryCode.create().toCharArray()))
        val state = checkNotNull(r.state())
        val bad = JSONObject(snapshot(1, "valid")).put("facts",
            JSONArray().put(JSONObject().put("id", "no-text"))).toString()
        assertTrue("actual restore parser refuses the malformed record",
            runCatching { MemoryRestoreInput.parse(bad) }.isFailure)
        assertTrue("the backup preflight must refuse a record that restore cannot read",
            runCatching { MemoryBackupSlots.sealed(state.key, state.header, bad) }.isFailure)
    }

    @Test fun staleCompletionCannotVerifyAChoiceThatWasCleared() {
        val prefs = FakePreferences()
        val ledger = BackupLedger(prefs, tmp.root, null)
        // A queued completion belongs to a previous destination.
        // A new choice removes the previous confirmation before its replacement is read.
        ledger.choose(BackupTarget.FOLDER, emptyList())
        assertEquals(0L, prefs.getLong("ok_FOLDER", 0L))
        ledger.record(BackupTarget.FOLDER, true, 100)
        assertEquals("a stale completion may not register a fresh success for a changed choice",
            0L, prefs.getLong("ok_FOLDER", 0L))
    }

    @Test fun damagedHeaderAndWrongSecretDoNotOpenAndEgb1StillOpens() {
        val ring = ring()
        val secret = "synthetic phrase"
        assertTrue(ring.set(Credential.PASSPHRASE, secret.toCharArray()))
        val state = checkNotNull(ring.state())
        val json = snapshot(1, "unchanged record")
        val bytes = BackupEnvelope.seal(state.key, state.header, json.toByteArray())
        val damaged = bytes.clone().apply { this[5] = (this[5].toInt() xor 1).toByte() }
        listOf(damaged, bytes.copyOf(bytes.size / 2)).forEach { bad ->
            assertTrue(runCatching { BackupEnvelope.open(secret.toCharArray(), bad) }.isFailure)
        }
        assertTrue(runCatching { BackupEnvelope.open("wrong".toCharArray(), bytes) }.isFailure)
        assertEquals(json, String(BackupEnvelope.open(secret.toCharArray(), bytes).plain))
        val salt = MemoryCrypto.newSalt()
        val legacy = MemoryBackup.seal(MemoryCrypto.passphraseKey(secret.toCharArray(), salt), salt, json)
        assertEquals(json, MemoryBackup.openBytes(legacy, secret.toCharArray()))
    }
}
