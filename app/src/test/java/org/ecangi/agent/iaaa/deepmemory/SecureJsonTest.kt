package org.ecangi.agent.iaaa.deepmemory

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator

class SecureJsonTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    @After fun clear() { DeviceKey.override = null; DeviceKey.resetForTests() }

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
        assertTrue(runCatching { SecureJson.read(f) {
            org.json.JSONObject(it) } }.exceptionOrNull() is SecureJson.Damaged)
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

    @Test fun onThePhoneNothingIsEverWrittenInPlainText() {
        DeviceKey.init(tmp.root)                                           // acts as the phone
        // Keystore busy / key not available right now
        DeviceKey.override = { null }
        assertTrue(runCatching { SecureJson.encode("secret") }.exceptionOrNull() is SecureJson.Damaged)
        val f = File(tmp.root, "chat.json")
        assertTrue(runCatching { SecureJson.write(f, "{\"secret\":1}") }.exceptionOrNull() is SecureJson.Damaged)
        assertFalse(f.exists()); assertFalse(File(f.path + ".tmp").exists())   // not even a temporary plain copy
        DeviceKey.override = { key }
        SecureJson.write(f, "{\"secret\":1}")
        assertTrue(MemoryCrypto.isSealed(f.readBytes()))
    }

    @Test fun anExistingSealedFileSurvivesATemporaryKeyFailure() {
        DeviceKey.init(tmp.root); DeviceKey.override = { key }
        val f = File(tmp.root, "facts.json"); SecureJson.write(f, "{\"v\":1}"); val before = f.readBytes()
        DeviceKey.override = { null }
        assertTrue(runCatching { SecureJson.write(f, "{\"v\":2}") }.isFailure)
        assertArrayEquals(before, f.readBytes())
        DeviceKey.override = { key }
        var read = ""; SecureJson.read(f) { read = it }; assertEquals("{\"v\":1}", read)
    }

    @Test fun anOldPlainFileIsMigratedOnlyWithTheKey() {
        DeviceKey.init(tmp.root)
        val f = File(tmp.root, "schedules.json").apply { writeText("[]") }
        DeviceKey.override = { null }
        assertEquals("[]", SecureJson.text(f))                              // still readable
        assertTrue(runCatching { SecureJson.write(f, "[1]") }.isFailure)   // but never rewritten in plain text
        assertEquals("[]", f.readText())
        DeviceKey.override = { key }; SecureJson.write(f, "[1]")
        assertTrue(MemoryCrypto.isSealed(f.readBytes()));
            assertTrue(MemoryCrypto.isSealed(File(f.path + ".prev").readBytes()))
    }
}
