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

    @Test fun whenNothingOpensTheCallerIsTold() {
        DeviceKey.override = { key }
        val f = File(tmp.root, "x.json").apply { writeBytes(MemoryCrypto.seal(key, "{}".toByteArray()).copyOf(10)) }
        assertTrue(runCatching { SecureJson.read(f) { org.json.JSONObject(it) } }.exceptionOrNull() is SecureJson.Damaged)
    }
}
