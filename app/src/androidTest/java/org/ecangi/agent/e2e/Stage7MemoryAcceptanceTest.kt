package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class Stage7MemoryAcceptanceTest {
    @Test fun damagedPrimaryRecoversItsEncryptedPredecessorAndNeverPublishesCorruptionAsEmpty() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        DeviceKey.init(context)
        assertNotNull("Android Keystore must be available to this isolated emulator", DeviceKey.get())
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "stage7-fixture").toFile()
        try {
            val file = File(root, "entries.json")
            val previous = File(file.path + ".prev")
            val trash = MemoryStore(File(root, "trash.json"))
            val memory = SovereignMemory(MemoryStore(file), trash)
            val first = memory.remember("synthetic", "safe")
            memory.remember("synthetic-2", "later")
            val before = previous.readBytes()
            assertTrue(MemoryCrypto.isSealed(before))
            file.writeText("[{}]")
            val restarted = SovereignMemory(MemoryStore(file), trash)
            assertEquals(listOf(first), restarted.recallAll())
            restarted.remember("new", "verified")
            assertArrayEquals(before, previous.readBytes())
            assertTrue(MemoryCrypto.isSealed(file.readBytes()))
            assertEquals("[{}]", root.listFiles()!!.single { it.name.startsWith("entries.json.damaged-") }.readText())
            file.writeText("{bad-primary")
            previous.writeText("{bad-predecessor")
            val damaged = SovereignMemory(MemoryStore(file), trash)
            assertTrue(runCatching { damaged.count() }.exceptionOrNull() is SecureJson.Damaged)
            assertTrue(runCatching { damaged.remember("never", "overwrites") }.exceptionOrNull() is SecureJson.Damaged)
            assertEquals("{bad-primary", file.readText())
            assertEquals("{bad-predecessor", previous.readText())
        } finally { root.deleteRecursively() }
        Unit
    }
}
