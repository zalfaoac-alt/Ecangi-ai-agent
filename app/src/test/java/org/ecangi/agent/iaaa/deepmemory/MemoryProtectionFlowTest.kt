package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.components.RecoveryActions
import org.ecangi.agent.iaaa.learning.DayPart
import org.ecangi.agent.iaaa.learning.ExperienceObserver
import org.ecangi.agent.iaaa.learning.LearningPermit
import org.ecangi.agent.iaaa.learning.Observation
import org.ecangi.agent.iaaa.learning.Outcome
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/** From his words to a copy that a forgotten passphrase cannot lose, through the app's own entry points. */
class MemoryProtectionFlowTest {
    @get:Rule val tmp = TemporaryFolder()
    private val phone by lazy { FakePhone(tmp.root) }
    private val ledger get() = BackupLedger(phone)
    private val said = "My name is Fixture"
    private val pending get() = File(phone.filesDir, "memory-restore-progress")

    @Before fun start() = phone.start()
    @After fun stop() = FakePhone.stop()

    private fun content(secret: String) =
        JSONObject(MemoryBackup.openBytes(checkNotNull(ledger.phone.newest()).readBytes(), secret.toCharArray()))

    @Test fun hisWordsAreInACopyThatEveryCredentialOpensAndAForgottenPassphraseIsReplaced() = runBlocking {
        DeepMemory.rememberWords(phone, said)
        assertTrue(MemoryWriteHealth.problems().isEmpty())
        assertFalse(MemoryBackup.autoBackup(phone))
        assertEquals("nothing is written before he enrolled", BackupProblem.NO_CREDENTIAL, ledger.problem)
        assertNull(ledger.phone.newest())
        assertTrue(MemoryBackup.setPassphrase(phone, "a forgotten one".toCharArray()))
        val code = RecoveryActions.newCode(phone, Credential.CODE_ONE)
        assertTrue(MemoryBackup.hasPassphrase(phone))
        assertTrue(MemoryBackup.setPassphrase(phone, "a new one of his".toCharArray()))
        MemoryBackup.autoBackup(phone, everywhere = true)
        listOf(code, "a new one of his").forEach { secret ->
            assertTrue(content(secret).getJSONArray("facts").toString().contains("Fixture"))
        }
        assertTrue(runCatching { content("a forgotten one") }.isFailure)
        assertEquals(Credential.CODE_ONE, MemoryBackup.checkCredential(phone, code.toCharArray()))
        val view = RecoveryActions.view(phone)
        assertTrue(checkNotNull(view.credentials[Credential.CODE_ONE]) > 0)
        assertNull(view.credentials.getValue(Credential.PASSPHRASE))
        assertTrue("a copy only inside Eagle is not protection", view.missing.contains(Missing.SECOND_COPY))
    }

    @Test fun memoryThatCannotBeReadNeverReplacesTheGoodCopyAndIsReported() = runBlocking {
        DeepMemory.rememberWords(phone, said)
        val code = RecoveryActions.newCode(phone, Credential.CODE_ONE)
        val good = checkNotNull(ledger.phone.newest()).readBytes()
        DeviceKey.override = { null }
        assertFalse(MemoryBackup.autoBackup(phone, everywhere = true))
        assertEquals(BackupProblem.MEMORY_UNREADABLE, ledger.problem)
        assertEquals(BackupProblem.MEMORY_UNREADABLE, RecoveryActions.view(phone).problem)
        assertFalse(MemoryBackup.setPassphrase(phone, "not now possible".toCharArray()))
        assertTrue(good.contentEquals(checkNotNull(ledger.phone.newest()).readBytes()))
        assertTrue(content(code).has("facts"))
    }

    @Test fun duringAnUnfinishedRestoreNothingIsWrittenOverItAndNothingIsLostSilently() = runBlocking {
        RecoveryActions.newCode(phone, Credential.CODE_ONE)
        pending.writeText("unfinished")
        assertTrue(MemoryBackup.restorePending(phone))
        assertFalse(MemoryBackup.autoBackup(phone))
        assertEquals(BackupProblem.RESTORE_PENDING, ledger.problem)
        DeepMemory.rememberWords(phone, said)
        assertTrue(MemoryWriteHealth.Kind.FACTS in MemoryWriteHealth.problems())
        assertEquals(0, DeepMemory.learnLocally(phone, said))
        val day = LocalDate.of(2026, 12, 23)
        fun seen() = Observation(day, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED))
        val permit = LearningPermit { true }
        ExperienceObserver.keep(phone, seen(), permit)
        assertTrue(ExperienceObserver.store(phone).load().days.isEmpty())
        assertTrue(pending.delete())
        ExperienceObserver.keep(phone, seen(), permit)
        assertEquals(2, ExperienceObserver.store(phone).load().days.getValue(day).tools.getValue("dial").worked)
    }

    @Test fun whenTheOldKeyIsGoneItsRingIsKeptAsideAndEnrolmentStartsAgain() = runBlocking {
        RecoveryActions.newCode(phone, Credential.CODE_ONE)
        assertTrue(RecoveryKeyring.of(phone).enrolled())
        assertTrue(RecoveryKeyring.setAside(phone))
        assertFalse(RecoveryKeyring.of(phone).enrolled())
        val kept = phone.getSharedPreferences("deepmemory", 0).getString("recovery_ring_of_lost_key", null)
        assertTrue(checkNotNull(kept).contains("CODE_ONE"))
        assertTrue("a present key is never treated as lost",
            runCatching { LostKeyRecovery.prepare(phone, ByteArray(0), "x".toCharArray()) }.isFailure)
    }
}
