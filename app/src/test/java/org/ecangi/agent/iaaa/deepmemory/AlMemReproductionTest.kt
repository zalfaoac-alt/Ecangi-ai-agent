package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.learning.DayPart
import org.ecangi.agent.iaaa.learning.ExperienceStore
import org.ecangi.agent.iaaa.learning.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/** Evidence only, never merged: the owner's requirements stated against the audited code e0bf221d. Each one fails there. */
class AlMemReproductionTest {
    @get:Rule val tmp = TemporaryFolder()
    private val main = File("src/main/java/org/ecangi/agent")
    private fun source(name: String) = main.walk().first { it.name == name }.readText()
    private fun everywhere() = main.walk().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
    private val day = LocalDate.of(2026, 12, 23)

    @Test fun alMem01_afterTheForgottenPassphraseIsReplacedTheOwnerCanStillOpenTheEarlierBackup() {
        fun key(pass: String, salt: ByteArray) = MemoryCrypto.passphraseKey(pass.toCharArray(), salt)
        val salt = MemoryCrypto.newSalt()
        val earlier = MemoryBackup.seal(key("forgotten passphrase", salt), salt, "{}")
        // All the owner has now is the replacement; the format offers no second credential.
        assertTrue(runCatching { MemoryBackup.openBytes(earlier, "replacement".toCharArray()) }.isSuccess)
    }

    @Test fun alMem02_anObservationWhoseSaveFailsIsStillCountedLater() {
        val blocked = File(tmp.root, "counts").apply { writeText("not a folder") }
        val store = ExperienceStore(File(blocked, ExperienceStore.FILE_NAME))
        val observed = { runCatching { store.record(day, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED)) } }
        assertTrue("ExperienceObserver wraps the save the same way", "runCatching" in source("ExperienceObserver.kt"))
        observed()
        assertTrue(blocked.delete())
        observed()
        assertEquals(2, store.load().days.getValue(day).tools.getValue("dial").worked)
    }

    @Test fun alMem03_aTimedBackupExistsAndItsFailureIsRecorded() {
        assertTrue("no timed work calls autoBackup", main.walk().filter { it.extension == "kt" }
            .any { "Worker" in it.readText() && "autoBackup(" in it.readText() })
    }

    @Test fun alMem04_authorizedStatisticsAreNotDropped() {
        val store = ExperienceStore(File(tmp.root, ExperienceStore.FILE_NAME))
        store.record(day.minusDays(400), DayPart.NIGHT, emptyMap())
        store.record(day, DayPart.NIGHT, emptyMap())
        assertEquals(setOf(day.minusDays(400), day), store.load().days.keys)
    }

    @Test fun alMem05_oneOrdinaryOperationDoesNotRefuseAnother() {
        val gate = MemoryRestoreAccess()
        assertEquals("ran", gate.localOr({ false }, "refused") { gate.localOr({ false }, "refused") { "ran" } })
    }

    @Test fun alMem06_afterTheDeviceKeyIsLostTheAppOffersAWayBack() {
        assertTrue("startOverAfterLoss has no caller in the app",
            Regex("DeviceKey\\.startOverAfterLoss\\(").containsMatchIn(everywhere()))
    }
}
