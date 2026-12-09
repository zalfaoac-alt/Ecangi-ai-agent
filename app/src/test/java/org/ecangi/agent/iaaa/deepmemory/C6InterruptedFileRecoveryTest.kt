package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import javax.crypto.spec.SecretKeySpec

/**
 * Deterministic interruption simulation at the real write's last key lookup, after the previous
 * snapshot is rotated or the damaged primary is quarantined. A truncated staging file models
 * bytes left by a process stop before atomic publication. No production hook or actual process kill.
 */
class C6InterruptedFileRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = SecretKeySpec(ByteArray(32) { 72 }, "AES")
    private val older = """{"version":1,"value":"older-confirmed"}"""
    private val current = """{"version":2,"value":"last-confirmed"}"""
    private val requested = """{"version":3,"value":"uncommitted-request"}"""
    private val file get() = File(tmp.root, "projects.json")
    private val prev get() = File(file.path + ".prev")
    private val staging get() = File(file.path + ".tmp")
    private class SimulatedStop : Error("synthetic process interruption before publication")
    private fun seal(text: String) = MemoryCrypto.seal(key, text.toByteArray(Charsets.UTF_8))
    private fun readVersion(): Int {
        var version = -1
        SecureJson.read(file) { version = JSONObject(it).getInt("version") }
        return version
    }
    private fun resetNotices() { SecureJson.recovered = null; SecureJson.setAside = null }
    @Before fun setup() { DeviceKey.override = { key }; resetNotices() }
    @After fun cleanup() { DeviceKey.override = null; resetNotices() }

    private fun stopBeforePublication(ready: () -> Boolean): ByteArray {
        val partial = seal(requested).copyOf(20)
        var reached = false
        DeviceKey.override = {
            if (ready()) {
                reached = true
                FileOutputStream(staging).use { out -> out.write(partial); out.fd.sync() }
                throw SimulatedStop()
            }
            key
        }
        try {
            assertThrows(SimulatedStop::class.java) { SecureJson.write(file, requested) }
        } finally {
            DeviceKey.override = { key }
        }
        assertTrue("the write must reach the specified pre-publication state", reached)
        assertArrayEquals(partial, staging.readBytes())
        resetNotices() // model a fresh process reading the surviving on-disk state
        return partial
    }

    @Test fun interruptedPrimaryPublicationKeepsLastConfirmedValue() {
        val primary = seal(current); val previous = seal(older)
        file.writeBytes(primary); prev.writeBytes(previous)
        val partial = stopBeforePublication { prev.exists() && prev.readBytes().contentEquals(primary) }
        assertArrayEquals(primary, file.readBytes())
        assertArrayEquals(primary, prev.readBytes()) // normal rotation completed before interruption
        assertEquals(2, readVersion())
        assertNull(SecureJson.recovered)
        assertArrayEquals(primary, file.readBytes())
        assertArrayEquals(primary, prev.readBytes())
        assertArrayEquals(partial, staging.readBytes())
        SecureJson.write(file, requested) // a later explicit retry can complete
        assertEquals(3, readVersion())
        assertArrayEquals(primary, prev.readBytes())
        assertFalse(staging.exists())
    }

    @Test fun interruptedRecoveryPublicationKeepsDamagedAndPreviousCopies() {
        val damaged = seal(current).copyOf(20); val previous = seal(older)
        file.writeBytes(damaged); prev.writeBytes(previous)
        assertEquals(1, readVersion())
        assertEquals(file.path, SecureJson.recovered)
        assertArrayEquals(damaged, file.readBytes())
        assertArrayEquals(previous, prev.readBytes())
        val partial = stopBeforePublication { !file.exists() }
        assertFalse("no new primary may be published before commit", file.exists())
        val quarantined = tmp.root.listFiles()!!.single { it.name.startsWith(file.name + ".damaged-") }
        assertArrayEquals(damaged, quarantined.readBytes())
        assertArrayEquals(previous, prev.readBytes())
        assertEquals(1, readVersion())
        assertEquals(file.path, SecureJson.recovered)
        assertArrayEquals(damaged, quarantined.readBytes())
        assertArrayEquals(previous, prev.readBytes())
        assertArrayEquals(partial, staging.readBytes())
        SecureJson.write(file, requested)
        assertEquals(3, readVersion())
        assertArrayEquals(previous, prev.readBytes())
        assertArrayEquals(damaged, quarantined.readBytes())
        assertFalse(staging.exists())
    }
}
