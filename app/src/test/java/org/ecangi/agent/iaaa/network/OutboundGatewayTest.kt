package org.ecangi.agent.iaaa.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import java.io.File
import javax.crypto.KeyGenerator

class OutboundGatewayTest {
    @Test fun hostOnlyNoPathNoQuery() {
        assertEquals("api.deepseek.com", OutboundGateway.hostOf("https://API.DeepSeek.com/v1/chat?key=SECRET"))
    }

    @Test fun ledgerKeepsHostPurposeSizeAndNeverTheSecretQuery() {
        val before = OutboundGateway.entries().size
        val e = OutboundGateway.record("https://generativelanguage.googleapis.com/v1/models?key=SECRET", "voice", 120, now = 5)
        assertEquals("generativelanguage.googleapis.com", e.host)
        assertEquals("voice", e.purpose)
        assertEquals(120L, e.bytes)
        assertFalse(e.toString().contains("SECRET"))
        assertEquals(before + 1, OutboundGateway.entries().size)
    }

    @Test fun ledgerIsBounded() {
        repeat(OutboundGateway.MAX_ENTRIES + 20) { OutboundGateway.record("https://a.example/x", "test", 1) }
        assertEquals(OutboundGateway.MAX_ENTRIES, OutboundGateway.entries().size)
    }

    @Test fun purposeIsRequired() {
        assertThrows(IllegalArgumentException::class.java) { OutboundGateway.record("https://a.example", " ", 1) }
    }

    @Test fun ledgerSurvivesRestartAndIsSealedOnDisk() {
        val dir = kotlin.io.path.createTempDirectory("ledger").toFile()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        DeviceKey.resetForTests()
        DeviceKey.override = { key }
        DeviceKey.init(dir)
        try {
            OutboundGateway.init(dir)
            OutboundGateway.record("https://secret-host.example/path?token=TOPSECRET", "test-purpose", 42, now = 9)
            val file = File(dir, "outbound_ledger.egm")
            assertTrue(file.isFile)
            assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("secret-host"))
            OutboundGateway.resetForTests()
            OutboundGateway.init(dir)
            val loaded = OutboundGateway.entries().single()
            assertEquals("secret-host.example", loaded.host)
            assertEquals("test-purpose", loaded.purpose)
            assertEquals(42L, loaded.bytes)
        } finally {
            DeviceKey.override = null
            DeviceKey.resetForTests()
            OutboundGateway.resetForTests()
            dir.deleteRecursively()
        }
    }
}
