package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Auditor re-test, EAG-011: SovereignMemory failure paths at 4e9602ce. */
class AuditEag011ReTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun key() = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun aRememberWithoutTheDeviceKeyFailsAndIsNotSeenNowOrAfterReopen() = runBlocking {
        val k = key()
        val file = File(tmp.root, "mem.json")
        val trash = File(tmp.root, "trash.json")
        try {
            DeviceKey.override = { k }
            val mem = SovereignMemory(MemoryStore(file), MemoryStore(trash))
            mem.remember("a", "1")
            DeviceKey.override = { null }
            val failed = runCatching { mem.remember("b", "2") }.isFailure
            assertTrue("remember must fail closed without the key", failed)
            assertFalse(mem.recallAll().any { it.key == "b" })
            DeviceKey.override = { k }
            val reopened = SovereignMemory(MemoryStore(file), MemoryStore(trash))
            assertFalse("failed entry must not appear after reopen", reopened.recallAll().any { it.key == "b" })
            reopened.remember("c", "3")
            assertFalse("failed entry must not be written by a later successful save",
                SovereignMemory(MemoryStore(file), MemoryStore(trash)).recallAll().any { it.key == "b" })
        } finally { DeviceKey.override = null }
    }

    @Test fun aDiskWriteFailureIsReportedAndNotSeenInSession() = runBlocking {
        val k = key()
        // Parent path is a regular file, so the write cannot create the file (an empty directory would be replaced).
        val blocker = File(tmp.root, "afile").apply { writeText("x") }
        val blocked = File(blocker, "mem.json")
        try {
            DeviceKey.override = { k }
            val mem = SovereignMemory(MemoryStore(blocked), MemoryStore(File(tmp.root, "t.json")))
            val failed = runCatching { mem.remember("d", "4") }.isFailure
            assertTrue("a failed disk write must surface as a failure", failed)
            assertFalse("failed entry must not be visible in this session", mem.recallAll().any { it.key == "d" })
        } finally { DeviceKey.override = null }
    }
}
