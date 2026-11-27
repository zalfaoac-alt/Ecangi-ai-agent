package org.ecangi.agent.iaaa.deepmemory

import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator

class SecureJsonTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    @After fun clear() { DeviceKey.override = null }

    @Test fun aPlainOldFileIsMigratedSealedAndThePreviousVersionIsSealedToo() {
        DeviceKey.override = { key }
        val f = File(tmp.root, "facts.json").apply { writeText("[\"old plain\"]") }
        var read = ""; SecureJson.read(f) { read = it }
        assertEquals("[\"old plain\"]", read)
        SecureJson.write(f, "[\"new\"]")
        assertTrue(MemoryCrypto.isSealed(f.readBytes()))
        assertTrue(MemoryCrypto.isSealed(File(f.path + ".prev").readBytes()))   // no plain copy left beside it
        SecureJson.read(f) { read = it }; assertEquals("[\"new\"]", read)
    }

    @Test fun aDamagedFileFallsBackToThePreviousVersion() {
        DeviceKey.override = { key }
        val f = File(tmp.root, "s.json")
        SecureJson.write(f, "{\"v\":1}"); SecureJson.write(f, "{\"v\":2}")
        f.writeBytes(f.readBytes().copyOf(20))   // cut short
        var read = ""; SecureJson.read(f) { read = it }
        assertEquals("{\"v\":1}", read)
    }

    @Test fun whenNothingOpensWithTheKeyFineTheBytesAreKeptAsideAndTheOwnerIsTold() {
        DeviceKey.override = { key }; SecureJson.setAside = null
        val broken = MemoryCrypto.seal(key, "{}".toByteArray()).copyOf(10)
        val f = File(tmp.root, "x.json").apply { writeBytes(broken) }
        var parsed = false
        SecureJson.read(f) { parsed = true }                                 // no dead end: starts afresh
        assertFalse(parsed); assertFalse(f.exists()); assertEquals("x.json", SecureJson.setAside)
        val kept = tmp.root.listFiles()!!.single { it.name.startsWith("x.json.damaged-") }
        assertArrayEquals(broken, kept.readBytes())                          // never deleted
        SecureJson.write(f, "{\"v\":1}")
        var read = ""; SecureJson.read(f) { read = it }; assertEquals("{\"v\":1}", read)
        SecureJson.setAside = null
    }

    @Test fun whenTheKeyIsMissingNothingIsTouchedAndTheCallerIsTold() {
        DeviceKey.override = { key }
        val f = File(tmp.root, "y.json"); SecureJson.write(f, "{\"v\":1}")
        val before = f.readBytes()
        DeviceKey.override = { null }
        assertTrue(runCatching { SecureJson.read(f) { org.json.JSONObject(it) } }.exceptionOrNull() is SecureJson.Damaged)
        assertArrayEquals(before, f.readBytes())
    }

    @Test fun aBrokenMainFileRecoveredFromPreviousCanBeSavedAgain() {
        DeviceKey.override = { key }
        val f = File(tmp.root, "r.json")
        SecureJson.write(f, "{\"v\":1}"); SecureJson.write(f, "{\"v\":2}")
        f.writeBytes(f.readBytes().copyOf(20))
        var read = ""; SecureJson.read(f) { read = it }; assertEquals("{\"v\":1}", read)
        SecureJson.write(f, "{\"v\":3}")                                   // broken bytes set aside, not a dead end
        SecureJson.read(f) { read = it }; assertEquals("{\"v\":3}", read)
        assertTrue(tmp.root.listFiles()!!.any { it.name.startsWith("r.json.damaged-") })
    }

    @Test fun withoutTheKeyASealedFileIsNeverOverwritten() {
        DeviceKey.override = { key }
        val f = File(tmp.root, "k.json"); SecureJson.write(f, "{\"v\":1}")
        DeviceKey.override = { null }
        assertTrue(runCatching { SecureJson.write(f, "{}") }.exceptionOrNull() is SecureJson.Damaged)
        DeviceKey.override = { key }
        var read = ""; SecureJson.read(f) { read = it }; assertEquals("{\"v\":1}", read)
    }
}
