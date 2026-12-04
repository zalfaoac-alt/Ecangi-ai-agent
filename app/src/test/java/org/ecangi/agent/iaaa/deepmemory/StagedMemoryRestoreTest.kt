package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.*
import org.junit.Test
import javax.crypto.spec.SecretKeySpec

class StagedMemoryRestoreTest {
    @Test fun anAlreadyQuarantinedStoreIsNotAHealthyEmptyBackupSource() {
        val root = java.nio.file.Files.createTempDirectory("quarantine-source-").toFile()
        try {
            val archived = java.io.File(root, "projects.json.damaged-1").also { it.writeText("retained evidence") }
            assertTrue(runCatching { StagedMemoryRestore.validateSource(root) }.exceptionOrNull() is SecureJson.Damaged)
            assertFalse(java.io.File(root, "projects.json").exists())
            assertEquals("retained evidence", archived.readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun aMalformedProjectAmongValidRowsCannotBeExportedAsAnIncompleteSnapshot() {
        val root = java.nio.file.Files.createTempDirectory("staged-source-").toFile()
        try {
            val projects = java.io.File(root, "projects.json")
            val before = """[{"id":"retained","name":"good"},{}]"""
            projects.writeText(before)
            assertTrue(runCatching { StagedMemoryRestore.validateSource(root) }.isFailure)
            assertEquals(before, projects.readText())
            val badNested = """[{"id":"retained","entries":{},"history":[]}]"""
            projects.writeText(badNested)
            assertTrue(runCatching { StagedMemoryRestore.validateSource(root) }.isFailure)
            assertEquals(badNested, projects.readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun aMissingSummaryWithPredecessorIsNotTreatedAsAnEmptySummary() {
        val root = java.nio.file.Files.createTempDirectory("staged-summary-").toFile()
        try {
            val path = java.io.File(root, "deepmemory/summaries.json")
            assertTrue(path.parentFile!!.mkdirs())
            val previous = java.io.File(path.path + ".prev").also { it.writeText("{bad") }
            assertTrue(runCatching { StagedMemoryRestore.validateSource(root) }.isFailure)
            assertFalse(path.exists())
            assertEquals("{bad", previous.readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun portableGenerationBudgetLeavesSpaceForOneRestoreStore() {
        assertTrue(MemoryRestoreJournal.portableBackupFits(14 * 1024 * 1024))
        assertFalse(MemoryRestoreJournal.portableBackupFits(14 * 1024 * 1024 + 1))
    }

    @Test fun stagingSealsLegacyBytesWithoutChangingExistingAuthenticatedBytes() {
        val old = DeviceKey.override
        try {
            DeviceKey.override = { SecretKeySpec(ByteArray(32) { 6 }, "AES") }
            val plain = """[{"id":"synthetic"}]"""
            val protected = StagedMemoryRestore.protectedCopy(plain.toByteArray())
            assertTrue(MemoryCrypto.isSealed(protected))
            assertEquals(plain, SecureJson.decode(protected))
            assertArrayEquals(protected, StagedMemoryRestore.protectedCopy(protected))
        } finally { DeviceKey.override = old }
    }
}
