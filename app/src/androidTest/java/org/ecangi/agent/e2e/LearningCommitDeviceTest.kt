package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.deepmemory.CommitGate
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.SqliteVault
import org.ecangi.agent.iaaa.learning.ExperienceInbox
import org.ecangi.agent.iaaa.learning.ExperienceStore
import org.ecangi.agent.iaaa.learning.LearningModule
import org.ecangi.agent.iaaa.learning.LearningPermit
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** AL-01-R1 on Android: the real key, real files and a real SQLite vault, with the owner's real Stop and switch. */
@RunWith(AndroidJUnit4::class)
class LearningCommitDeviceTest : InstrumentationBase() {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val root by lazy { File(app.cacheDir, "commit-" + UUID.randomUUID()).apply { mkdirs() } }
    private val database = "commit_" + UUID.randomUUID() + ".db"
    private val vault = SecureJson.vault
    private val registry get() = ModuleRegistry.forApp(app)

    @Before fun start() { ScreenPolicy.resume(byOwner = true); switch(true) }
    @After fun end() {
        SecureJson.vault = vault
        ScreenPolicy.resume(byOwner = true)
        switch(true)
        app.deleteDatabase(database)
        root.deleteRecursively()
    }

    private fun switch(on: Boolean) = registry.setEnabled(LearningModule.ID, on)
    private fun stop() { ScreenPolicy.stopAll(byOwner = true) }
    private fun off() { switch(false) }
    private fun gate() = LearningPermit.gate(listOf(checkNotNull(LearningPermit.of(registry))))

    /** The new record is sealed and stored but not yet current when he stops; then storage goes on. */
    private fun nothingLands(file: File, revoke: () -> Unit) {
        val before = checkNotNull(SecureJson.text(file))
        val permitted = gate()
        val ready = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        var landed = true
        val writer = thread {
            landed = SecureJson.writeWhen(file, "[2]", CommitGate { step ->
                ready.countDown()
                goOn.await(HANG, TimeUnit.SECONDS)
                permitted.commit(step)
            })
        }
        assertTrue(ready.await(HANG, TimeUnit.SECONDS))
        revoke()
        assertFalse("complete at once: it can no longer take effect", LearningPermit.unresolved.value)
        goOn.countDown()
        writer.join()
        assertFalse(landed)
        assertEquals(before, SecureJson.text(file))
        assertFalse(File(file.path + ".tmp").exists())
    }

    @Test fun nothingLandsInTheLearningFilesAfterStopOrTheSwitchReturned() {
        for (name in listOf(ExperienceStore.FILE_NAME, ExperienceInbox.FILE_NAME)) for (revoke in listOf(::stop, ::off)) {
            assertFalse("learning is stored in files of its own", SecureJson.isRouted(File(app.filesDir, name)))
            val file = File(root, name)
            SecureJson.write(file, "[1]")
            nothingLands(file, revoke)
            ScreenPolicy.resume(byOwner = true)
            switch(true)
        }
    }

    @Test fun nothingLandsInTheVaultAfterStopOrTheSwitchReturned() {
        val real = SqliteVault.open(app, database, root)
        SecureJson.vault = real
        val file = File(root, "improvement_log.json")
        listOf("[0]", "[1]").forEach { SecureJson.write(file, it) }
        val row = checkNotNull(real.load(file.name))
        for (revoke in listOf(::stop, ::off)) {
            nothingLands(file, revoke)
            val now = checkNotNull(real.load(file.name))
            assertArrayEquals(row.body, now.body)
            assertArrayEquals(row.prev, now.prev)
            ScreenPolicy.resume(byOwner = true)
            switch(true)
        }
        assertTrue(SecureJson.writeWhen(file, "[3]", gate()))
        assertEquals("[3]", SecureJson.text(file))
    }

    private companion object { const val HANG = 20L }
}
