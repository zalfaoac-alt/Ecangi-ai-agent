package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MemoryRestoreJournalTest {
    @get:Rule val temp = TemporaryFolder()
    private val backup = "fixture backup, no personal records".toByteArray()
    private fun journalFile() = File(temp.root, "progress")

    @Test fun aFreshInstanceResumesWithoutReapplyingCompletedStores() {
        val marker = journalFile()
        val applied = mutableListOf<Int>()
        val first = listOf<() -> Unit>(
            { applied += 0 }, { applied += 1 }, { error("simulated interruption") }, { applied += 3 }
        )
        assertTrue(runCatching { MemoryRestoreJournal(marker).apply(backup, first) }.isFailure)
        assertEquals(listOf(0, 1), applied)
        val reopened = MemoryRestoreJournal(marker)
        assertTrue(reopened.pending())
        assertEquals(2, reopened.nextStage(backup))
        assertTrue(reopened.apply(backup, (0..3).map { i -> { applied += i } }))
        assertEquals(listOf(0, 1, 2, 3), applied)
        assertFalse(reopened.pending())
    }

    @Test fun anUnsettledStoreCanReapplyWithoutDuplicateRecords() {
        val marker = journalFile()
        val store = File(temp.root, "store")
        val records = { store.takeIf(File::exists)?.readLines().orEmpty().toSet() }
        val write = { store.writeText((records() + "one").joinToString("\n")) }
        val stages = listOf<() -> Unit>({ write(); error("power loss after write") }, {}, {}, {})
        assertTrue(runCatching { MemoryRestoreJournal(marker).apply(backup, stages) }.isFailure)
        assertEquals(0, MemoryRestoreJournal(marker).nextStage(backup))
        MemoryRestoreJournal(marker).apply(backup, listOf(write, {}, {}, {}))
        assertEquals(listOf("one"), store.readLines())
    }

    @Test fun restoreCarriesFactsSummariesAndProjectsThroughARealFileRetry() {
        val marker = journalFile()
        val f = File(temp.root, "facts.json")
        val q = File(temp.root, "summaries.json")
        val p = File(temp.root, "projects.json")
        val facts = org.json.JSONArray("""[{"id":"f","text":"Fixture preference","updated":1}]""")
        val summaries = org.json.JSONObject("""{"s":{"covered":2,"text":"Synthetic summary"}}""")
        val projects = org.json.JSONArray("""[{"id":"p","name":"Synthetic project","updated":1}]""")
        val originalKey = DeviceKey.override
        DeviceKey.override = { javax.crypto.spec.SecretKeySpec(ByteArray(32) { 1 }, "AES") }
        try {
            val first = listOf<() -> Unit>({ FactStore(f).mergeFrom(facts); error("interrupted after writing") }, {},
                {}, {})
            assertTrue(runCatching { MemoryRestoreJournal(marker).apply(backup, first) }.isFailure)
            assertEquals(1, FactStore(f).all().size)
            MemoryRestoreJournal(marker).apply(backup, listOf(
                { FactStore(f).mergeFrom(facts); Unit },
                { SessionSummaries(q).mergeFrom(summaries); Unit },
                { assertTrue(MemoryBackup.mergeSessions(emptyList(), emptyList()).isEmpty()) },
                { org.ecangi.agent.iaaa.projects.ProjectStore(p).mergeFrom(projects); Unit }
            ))
            assertEquals("Fixture preference", FactStore(f).all().single().text)
            assertEquals("Synthetic summary", SessionSummaries(q).get("s")?.text)
            assertEquals("Synthetic project", org.ecangi.agent.iaaa.projects.ProjectStore(p).all().single().name)
            assertFalse(marker.exists())
        } finally {
            DeviceKey.override = originalKey
        }
    }

    @Test fun wrongBackupOrCorruptCheckpointNeverEntersAStore() {
        val marker = journalFile()
        val stages = listOf<() -> Unit>({ error("interrupted") }, {}, {}, {})
        assertTrue(runCatching { MemoryRestoreJournal(marker).apply(backup, stages) }.isFailure)
        var touched = false
        val inspect = List(4) { { touched = true } }
        assertTrue(runCatching { MemoryRestoreJournal(marker).apply("another".toByteArray(),
            inspect) }.exceptionOrNull() is SecureJson.Damaged)
        assertFalse(touched)
        assertTrue(MemoryRestoreJournal(marker).pending())
        marker.writeText("corrupt")
        assertTrue(runCatching { MemoryRestoreJournal(marker).apply(backup,
            inspect) }.exceptionOrNull() is SecureJson.Damaged)
        assertFalse(touched)
    }

    @Test fun aCheckpointSymlinkLeftAfterAStageCannotOverwriteAnotherStore() {
        val marker = journalFile()
        val victim = File(temp.root, "other-store").apply { writeText("preserve synthetic bytes") }
        val stage = File(temp.root, "progress.new")
        val attempted = runCatching {
            MemoryRestoreJournal(marker).apply(backup, listOf(
                { java.nio.file.Files.createSymbolicLink(stage.toPath(), victim.toPath()); Unit }, {}, {}, {}))
        }
        assertEquals("preserve synthetic bytes", victim.readText())
        assertTrue("unsafe checkpoint must fail", attempted.isFailure)
        assertTrue("restore remains pending", MemoryRestoreJournal(marker).pending())
    }

    @Test fun inabilityToPersistTheCheckpointPreventsAnyStoreUpdate() {
        val marker = File(File(temp.root, "absent-parent"), "progress")
        var touched = false
        assertTrue(runCatching { MemoryRestoreJournal(marker).apply(backup, List(4) { { touched = true } }) }.isFailure)
        assertFalse(touched)
    }
}
