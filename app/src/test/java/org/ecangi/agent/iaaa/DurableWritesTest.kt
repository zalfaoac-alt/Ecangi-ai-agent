package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * REL-12: a file that must survive is written whole or not at all. Every place that writes bytes straight to a file is
 * named here with the reason it may; a new one fails this test until it uses StorageRecovery or gives its reason.
 */
class DurableWritesTest {
    private val direct = Regex("""\.(?:writeText|writeBytes|appendText|appendBytes)\(|\.outputStream\(\)|FileOutputStream\(|FileChannel\.open\(|Files\.new(?:ByteChannel|OutputStream)\(|\.copyTo\(""")

    /** File to how many such places it holds, and why each is safe. */
    private val known = mapOf(
        // Write a temporary file, force it to the disk, then rename it over the old one.
        "StorageRecovery.kt" to 2, "CommitGate.kt" to 1, "SourceLedger.kt" to 1,
        "ModuleStateFile.kt" to 1, "CouncilBrake.kt" to 1, "SealedKeyVault.kt" to 1, "BackupPlaces.kt" to 1,
        "MemoryRestoreVerification.kt" to 1, "MemoryRestoreJournal.kt" to 2, "VaultInstaller.kt" to 1,
        "LostKeyJournal.kt" to 1, "ArchiveFiles.kt" to 1,
        // BackgroundTaskStore writes the staged file then forces its parent directory after the atomic move.
        // BackgroundResearchJournal uses SecureJson for payload writes; its only direct open is read-only
        // parent-directory fsync before the durable operation is acknowledged (journal restart tests).
        // It also writes a one-byte Stop mark beside the list and forces it to the disk, for a Stop whose list cannot
        // be saved at that moment (no key, full storage); the next save settles it.
        "BackgroundTaskStore.kt" to 3, "BackgroundResearchJournal.kt" to 1,
        // FileChannel included: AuditSpendLedger opens a lock marker and forces the staged part;
        // the remaining two calls force the parent directory without writing payload bytes.
        "AuditSpendLedger.kt" to 2, "LostKeyRecovery.kt" to 1, "TaskDispatchFence.kt" to 1,
        // Cognition lab: staged snapshot and directory fsync, plus a zero-byte OS publication lock.
        // Atomic move in the app-private directory is fenced by that lock and refuses an existing differing target.
        // AnchoredFileJournalTest proves failed seal and stale writers preserve the preceding authenticated history.
        "AnchoredFileJournal.kt" to 3,
        // One read-only directory fsync after the sealed genesis anchor, before snapshot publication.
        "CognitionAnchor.kt" to 1,
        // Fill the hidden file of StorageRecovery.land, DocumentFiles.save or ChatExport.save, never a final name.
        "SaveToFileNativeTool.kt" to 1, "FileIntake.kt" to 1, "CameraCapture.kt" to 1, "DocumentFiles.kt" to 1,
        "OoxmlDocuments.kt" to 1, "DocumentPdfWriter.kt" to 1, "PdfText.kt" to 1, "PictureCopy.kt" to 1,
        "FileWords.kt" to 2, "ChatExport.kt" to 1,
        // A mark that counts by being there; its text is never read.
        "DeviceKey.kt" to 2, "DeepMemoryRecall.kt" to 2, "OwnerStopDecision.kt" to 1,
        // Scratch copies in the cache, read once and removed.
        "ArchiveFormatAdapter.kt" to 1, "GmailAttachmentFiles.kt" to 1, "CommitmentPhone.kt" to 2,
        "ReadDocumentNativeTool.kt" to 1, "WebPdf.kt" to 1, "AuditFileFixture.kt" to 2, "PhonePdf.kt" to 1,
        "UpdateCheck.kt" to 1,
        // The public meaning model: a part file, taken only when its SHA-256 is right, and brought again when it is
        // not.
        "MeaningFiles.kt" to 1,
        // A copy kept of a file that is already damaged; the damaged one itself stays.
        "FactBackend.kt" to 1,
        // Written to a place he chose outside Eagle, or to the printer; checked there.
        "ExportLauncher.kt" to 1, "PrintFile.kt" to 1, "PhotoTools.kt" to 1,
        // Memory only, or a method of another kind with this name.
        "StreamUsageTap.kt" to 1, "PdfFormatAdapter.kt" to 3
    )

    private val sources = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    private fun places(file: File) = file.readLines().filterNot { it.trimStart().let { l ->
        l.startsWith("*") || l.startsWith("//") } }
        .sumOf { direct.findAll(it).count() }

    @Test fun everyDirectWriteIsKnownAndHasItsReason() {
        val found = sources.walkTopDown().filter { it.extension == "kt" }.map { it.name to places(it) }.filter {
            it.second > 0 }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
        assertTrue("the scan must see the sources", found.size > 20)
        assertEquals(known.toSortedMap().toString(), found.toSortedMap().toString())
    }

    @Test fun theScanSeesADirectWrite() {
        val sample = File.createTempFile("sample", ".kt").apply { deleteOnExit() }
        sample.writeText("fun save(f: File) {\n    f.writeText(\"x\")\n    // f.writeText(\"y\")\n}\n")
        assertEquals(1, places(sample))
        sample.writeText("fun save(f: File) { FileChannel.open(f.toPath(), WRITE); Files.newOutputStream(f.toPath()) }")
        assertEquals("NIO writers must be counted, too", 2, places(sample))
    }
}
