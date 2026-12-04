package org.ecangi.agent.iaaa

import java.io.File
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExplicitMemorySnapshotTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun oneSnapshotIncludesEachCommittedIdExactlyOnceThroughMoveAndRestore() = runBlocking {
        val memory = SovereignMemory(MemoryStore(File(folder.root, "entries.json")))
        val active = memory.remember("visible", "fixture")
        val moving = memory.remember("move", "fixture")
        assertEquals(listOf(active, moving) to emptyList<SovereignMemory.Entry>(), memory.snapshot())
        assertTrue(memory.forget(moving.id))
        assertEquals(listOf(active) to listOf(moving), memory.snapshot())
        assertTrue(memory.restore(moving.id))
        assertEquals(listOf(active, moving) to emptyList<SovereignMemory.Entry>(), memory.snapshot())
    }

    @Test fun duplicateIsPrivateAndEncryptedRawMigrationCopiesPersistOnlyUntilExplicitPurge() = runBlocking {
        val active = File(folder.root, "explicit.json")
        val previous = File(active.path + ".prev")
        val legacyTrash = File(folder.root, "explicit_trash.json")
        val rawActive = """[{"id":"duplicate","key":"proof","value":"active-edge"}]""".toByteArray()
        val rawPrevious = """[{"id":"duplicate","key":"proof","value":"earlier-edge"}]""".toByteArray()
        val rawTrash = """[{"id":"duplicate","key":"proof","value":"trash-edge"}]""".toByteArray()
        active.writeBytes(rawActive)
        previous.writeBytes(rawPrevious)
        legacyTrash.writeBytes(rawTrash)
        val beforeOverride = DeviceKey.override
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        try {
            DeviceKey.override = { key }
            val memory = SovereignMemory(MemoryStore(active))
            assertTrue(memory.snapshot().first.isEmpty())
            assertEquals(listOf("trash-edge"), memory.snapshot().second.map { it.value })
            val newEntry = memory.remember("safe", "not purged")
            val archives = folder.root.listFiles()!!.filter { it.name.startsWith("explicit.json.legacy-active-") }
            assertEquals(2, archives.size)
            val originals = archives.map {
                val sealed = it.readBytes()
                assertTrue(MemoryCrypto.isSealed(sealed))
                MemoryCrypto.open(key, sealed).decodeToString()
            }.toSet()
            assertEquals(setOf(rawActive.decodeToString(), rawPrevious.decodeToString()), originals)
            assertArrayEquals(rawTrash, legacyTrash.readBytes())

            assertEquals(1, memory.emptyTrash())
            assertTrue(archives.none(File::exists))
            assertEquals("[]", MemoryCrypto.open(key, legacyTrash.readBytes()).decodeToString())
            active.writeText("[{}]")
            val recovered = SovereignMemory(MemoryStore(active))
            assertEquals(listOf(newEntry) to emptyList<SovereignMemory.Entry>(), recovered.snapshot())
        } finally { DeviceKey.override = beforeOverride }
    }

    @Test fun damagedExistingMigrationArchiveCannotHideAnOverwriteOfLegacyBytes() = runBlocking {
        val active = File(folder.root, "legacy.json")
        val legacy = """[{"id":"retained","key":"existing","value":"fixture"}]"""
        active.writeText(legacy)
        val fault = MemoryStore(active) { file, content ->
            if (file == active) throw java.io.IOException("simulated final commit interruption")
            StorageRecovery.writeAtomically(file, content)
        }
        assertTrue(runCatching { SovereignMemory(fault).remember("new", "not published") }.isFailure)
        val archive = folder.root.listFiles()!!.single { it.name.startsWith("legacy.json.legacy-active-") }
        archive.writeText("damaged fixture")
        val reopened = SovereignMemory(MemoryStore(active))
        assertTrue(runCatching { reopened.remember("new", "must not overwrite") }.exceptionOrNull()
            is org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged)
        assertEquals(legacy, active.readText())
        assertEquals("damaged fixture", archive.readText())
    }
}
