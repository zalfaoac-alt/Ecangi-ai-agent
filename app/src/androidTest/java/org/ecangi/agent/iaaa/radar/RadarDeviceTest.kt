package org.ecangi.agent.iaaa.radar

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RadarDeviceTest {
    @Test fun encryptedDeviceStateSurvivesReopenAndRevokedGenerationCannotCommit() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(app.noBackupFilesDir, "radar-test-" + UUID.randomUUID()).apply { mkdirs() }
        val scoped = object : ContextWrapper(app) { override fun getNoBackupFilesDir() = directory }
        try {
            val config = RadarConfig("Lebanon", "fixture-identifier", true, true, true)
            val first = RadarStateStore(EncryptedRadarPersistence(scoped)).configure(config)
            val bytes = File(directory, "radar_state.json").readBytes()
            assertTrue(org.ecangi.agent.iaaa.deepmemory.MemoryCrypto.isSealed(bytes))
            assertFalse(String(bytes).contains(config.appName))
            val reopened = RadarStateStore(EncryptedRadarPersistence(scoped))
            assertEquals(first, reopened.snapshot())
            val stopped = reopened.disable()
            assertFalse(stopped.config!!.approved)
            assertNull(reopened.commit(first.generation,
                RadarScan(ScanState.COMPLETE, emptyList(), emptyList(), emptyMap(), 0), Instant.now(), true))
        } finally {
            directory.deleteRecursively()
        }
    }
}
