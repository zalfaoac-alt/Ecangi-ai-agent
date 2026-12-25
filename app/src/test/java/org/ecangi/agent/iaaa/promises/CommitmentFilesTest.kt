package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CommitmentFilesTest {
    @get:Rule val cache = TemporaryFolder()

    private class Storage(private val inside: Map<String, List<CommitmentFiles.Entry>>) : CommitmentFiles.Tree {
        val lost = mutableSetOf<String>()
        val opened = mutableListOf<String>()
        override fun root(picked: String) = if (picked in lost) null else folder(picked)
        override fun children(picked: String, folder: CommitmentFiles.Entry) = inside[folder.id].orEmpty()
        override fun copy(entry: CommitmentFiles.Entry, target: File): Boolean {
            opened += entry.name
            target.writeText("Text of ${entry.name}")
            return true
        }
    }

    private companion object {
        fun folder(id: String) = CommitmentFiles.Entry("content://$id", id, id, true, 0, 0)
        fun file(name: String, modified: Long = 1, size: Long = 10) =
            CommitmentFiles.Entry("content://$name", name, name, false, modified, size)
    }

    private val storage = Storage(mapOf(
        "work" to listOf(file("offer.pdf"), file("song.mp3"), folder("work/private"), folder("work/clients"),
            file("huge.pdf", size = 90_000_000)),
        "work/private" to listOf(file("salary.docx")), "work/clients" to listOf(file("dana.docx")),
        "other" to listOf(file("secret.txt"))))

    private fun read(state: CommitmentState) = runBlocking {
        CommitmentFiles(storage, { it.readText() }, cache.root).read(state, NOW)
    }

    private fun allowing(allowed: Set<String>, blocked: Set<String> = emptySet()) =
        CommitmentState(CommitmentSettings(allowedFolders = allowed, blockedFolders = blocked))

    @Test fun onlyAllowedFoldersAndNeverABlockedOneInside() {
        val read = read(allowing(setOf("work"), setOf("work/private")))
        assertEquals(setOf("offer.pdf", "dana.docx"), storage.opened.toSet())
        assertEquals(setOf("offer.pdf", "dana.docx"), read.threads.map { it.label }.toSet())
        assertEquals("content://offer.pdf", read.threads.first { it.label == "offer.pdf" }.uri)
        assertTrue("private copies are removed", cache.root.listFiles().orEmpty().isEmpty())
        assertEquals(SourceOutcome.OK, read.report.outcome)
    }

    @Test fun withNoFolderNothingIsReadAndALostPermissionIsNotAnEmptyFolder() {
        assertEquals(SourceOutcome.OFF, read(CommitmentState()).report.outcome)
        storage.lost += "work"
        assertEquals(SourceOutcome.UNAVAILABLE, read(allowing(setOf("work"))).report.outcome)
        assertEquals(SourceOutcome.PARTIAL, read(allowing(setOf("work", "other"))).report.outcome)
    }

    @Test fun aBlockedFolderThatCannotBeRecognisedStopsTheReading() {
        storage.lost += "work/private"
        val read = read(allowing(setOf("work"), setOf("work/private")))
        assertTrue(storage.opened.isEmpty())
        assertEquals(SourceOutcome.UNAVAILABLE, read.report.outcome)
    }

    @Test fun aFileIsReadOncePerVersion() {
        val first = read(allowing(setOf("other")))
        assertEquals(1, first.threads.size)
        val again = read(first.state)
        assertTrue(again.threads.isEmpty())
        assertEquals(SourceOutcome.OK, again.report.outcome)
        assertEquals(1, storage.opened.size)
    }

    @Test fun aFileThatNeverOpensIsTriedForSomeTimeThenCountedAndNeverHoldsUpTheOthers() = runBlocking {
        val tree = object : CommitmentFiles.Tree by storage {
            override fun copy(entry: CommitmentFiles.Entry, target: File) = false
        }
        var state = allowing(setOf("other"))
        var skipped = 0
        var tries = 0
        repeat(48) { hour ->
            val read = CommitmentFiles(tree, { it.readText() }, cache.root).read(state, NOW + hour * 3_600_000L)
            if (read.state.files != state.files) tries++
            if (tries in 1 until FileProgress.MOST) assertEquals(SourceOutcome.PARTIAL, read.report.outcome)
            skipped += read.skipped
            state = read.state
        }
        assertEquals(FileProgress.MOST, tries)
        assertEquals("said once, as given up", 1, skipped)
    }

    @Test fun aFileWithoutTextIsCountedAtOnceAndAWithdrawnPermissionOpensNothing() = runBlocking {
        val read = CommitmentFiles(storage, { " " }, cache.root).read(allowing(setOf("other")), NOW)
        assertEquals(1, read.skipped)
        assertEquals(SourceOutcome.PARTIAL, read.report.outcome)
        storage.opened.clear()
        CommitmentFiles(storage, { it.readText() }, cache.root) { false }.read(allowing(setOf("work")), NOW)
        assertTrue(storage.opened.isEmpty())
    }

    @Test fun aFolderInsideABlockedOneIsClosedAndTheRestIsStillRead() {
        val read = read(allowing(setOf("work/clients", "other"), setOf("work")))
        assertEquals(listOf("secret.txt"), storage.opened)
        assertEquals(SourceOutcome.OK, read.report.outcome)
    }
}
