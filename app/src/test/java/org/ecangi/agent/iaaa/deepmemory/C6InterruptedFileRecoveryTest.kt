package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import javax.crypto.spec.SecretKeySpec

/**
 * Deterministic interruption simulation at the actual final commit gate, before the previous
 * snapshot rotates or a damaged primary is quarantined. A truncated staging file models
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
        assertThrows(SimulatedStop::class.java) {
            SecureJson.writeWhen(file, requested, CommitGate {
                assertTrue("the old confirmed generation must be intact until the final commit", ready())
                reached = true
                throw SimulatedStop()
            })
        }
        assertTrue("the real write must reach the final gate", reached)
        // Model bytes a killed process could leave behind; the normal caught exception cleaned its own staging.
        assertFalse(staging.exists())
        FileOutputStream(staging).use { out -> out.write(partial); out.fd.sync() }
        assertArrayEquals(partial, staging.readBytes())
        resetNotices()
        return partial
    }

    @Test fun interruptedPrimaryPublicationKeepsLastConfirmedValue() {
        val primary = seal(current); val previous = seal(older)
        file.writeBytes(primary); prev.writeBytes(previous)
        val partial = stopBeforePublication { file.readBytes().contentEquals(primary) && prev.readBytes().contentEquals(
            previous) }
        assertArrayEquals(primary, file.readBytes())
        assertArrayEquals(previous, prev.readBytes()) // rotation is now inside the final commit
        assertEquals(2, readVersion())
        assertNull(SecureJson.recovered)
        assertArrayEquals(primary, file.readBytes())
        assertArrayEquals(previous, prev.readBytes())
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
        val partial = stopBeforePublication { file.readBytes().contentEquals(damaged) && prev.readBytes().contentEquals(
            previous) }
        assertArrayEquals("no new primary may be published before commit", damaged, file.readBytes())
        assertFalse(tmp.root.listFiles()!!.any { it.name.startsWith(file.name + ".damaged-") })
        assertArrayEquals(previous, prev.readBytes())
        assertEquals(1, readVersion())
        assertEquals(file.path, SecureJson.recovered)
        assertArrayEquals(damaged, file.readBytes())
        assertArrayEquals(previous, prev.readBytes())
        assertArrayEquals(partial, staging.readBytes())
        SecureJson.write(file, requested)
        assertEquals(3, readVersion())
        assertArrayEquals(previous, prev.readBytes())
        val quarantined = tmp.root.listFiles()!!.single { it.name.startsWith(file.name + ".damaged-") }
        assertArrayEquals(damaged, quarantined.readBytes())
        assertFalse(staging.exists())
    }
}
