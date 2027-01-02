package org.ecangi.agent.iaaa.live

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.documents.DocumentFiles
import org.ecangi.agent.iaaa.documents.DocumentRequest
import org.ecangi.agent.iaaa.tools.ReadDocumentNativeTool
import org.ecangi.agent.iaaa.tools.formats.TextFormatAdapter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.coroutineContext

class LiveExecutionJournalTest {
    @Test fun journalFollowsCoroutineContextAndApprovalCannotBecomeAFileReceipt() = runBlocking {
        val journal = LiveExecutionJournal("turn-1") { 123 }
        withContext(journal) {
            val observed = requireNotNull(coroutineContext[LiveExecutionJournal])
            assertSame(journal, observed)
            observed.waitingApproval("model supplied text cannot leak", "save_to_file")
            assertEquals(LivePhase.WAITING_APPROVAL, journal.events.value.single().phase)
            observed.finished("model supplied text cannot leak", "save_to_file", false, "APPROVAL_REQUIRED_OR_DENIED")
            val event = journal.events.value.single()
            assertEquals(LivePhase.BLOCKED, event.phase)
            assertEquals(LiveReason.APPROVAL_NOT_GRANTED, event.reason)
            assertEquals("1", event.callId)
            assertEquals(123L, event.timestampMs)
            assertNull(event.evidence)
            assertFalse(journal.recentTransitions().toString().contains("model supplied text"))
        }
    }

    @Test fun interruptedWriteUnknownAndInterruptedReadCancelledWithoutReplay() {
        val journal = LiveExecutionJournal()
        journal.started("write", "save_to_file")
        journal.started("read", "read_saved_file")
        journal.endObservation()
        val (write, read) = journal.events.value
        assertEquals(LivePhase.UNVERIFIED, write.phase)
        assertEquals(LiveReason.OUTCOME_UNKNOWN, write.reason)
        assertEquals(LivePhase.CANCELLED, read.phase)
        journal.finished("write", "save_to_file", true,
            """{"filename":"document.txt","saved":true,"readBack":true,"bytes":1}""")
        assertSame(write, journal.events.value.first())
    }

    @Test fun replayOfTerminalOrUntrackedCallCannotOverwriteEvidenceAndStorageIsBounded() {
        val journal = LiveExecutionJournal()
        journal.started("unsupported", "screen_tap")
        assertTrue(journal.events.value.isEmpty())
        repeat(140) { i ->
            journal.started("id-$i", "read_saved_file")
            journal.finished("id-$i", "read_saved_file", false, "TOOL_FAILED")
            journal.started("id-$i", "read_saved_file")
        }
        assertEquals(LiveExecutionJournal.MAX_VISIBLE_CALLS, journal.events.value.size)
        assertTrue(journal.events.value.all { it.phase == LivePhase.FAILED })
        assertEquals(140L, journal.events.value.last().callId.toLong())
        assertTrue(journal.recentTransitions().size <= 72)
    }

    @Test fun createdAndReadDocumentEvidenceComesFromRealAuthoredBytesOnDisk() = runBlocking {
        val root = Files.createTempDirectory("eagle-live-receipt-test").toFile()
        try {
            val content = "This paragraph is written to, then read from, a real test file."
            val args = JSONObject().put("format", "md").put("title", "Actual document").put("content",
                JSONObject().put("blocks", JSONArray().put(JSONObject().put("type", "paragraph").put("text", content))))
            val journal = LiveExecutionJournal()
            journal.started("make", "create_document", args)
            assertEquals(LivePhase.RUNNING, journal.events.value.single().phase)
            val receipt = DocumentFiles(root, { _, _, _ -> error("not a PDF") }, { error("not a PDF") })
                .create(DocumentRequest.parse(args))
            val actual = File(root, receipt.file)
            assertTrue(actual.isFile)
            assertTrue(actual.readText().contains(content))
            val toolResult = JSONObject().put("saved", true).put("verified", true).put("file", receipt.file)
                .put("bytes", receipt.bytes).put("checks", JSONArray(receipt.checks)).toString()
            journal.finished("make", "create_document", true, toolResult)
            assertEquals(LivePhase.VERIFIED, journal.events.value.single().phase)
            assertEquals(actual.name, journal.events.value.single().evidence?.displayName)
            assertEquals(actual.length(), journal.events.value.single().evidence?.bytes)
            val approvedRead = JSONObject().put("filename", receipt.file)
            journal.started("read", "read_document", approvedRead)
            val result = ReadDocumentNativeTool(root, adapters = listOf(TextFormatAdapter())).execute(approvedRead)
            journal.finished("read", "read_document", true, result)
            val observed = journal.events.value.last()
            assertEquals(LivePhase.OBSERVED, observed.phase)
            assertEquals(LiveEvidenceKind.DOCUMENT_EXTRACTED, observed.evidence?.kind)
            assertEquals(actual.readText().length, observed.evidence?.textCharacters)
            assertFalse(journal.recentTransitions().toString().contains(content))
            assertFalse(journal.recentTransitions().toString().contains(root.path))
        } finally {
            root.deleteRecursively()
        }
    }

    /** STR-03: any tool is named while it runs, also those without a row in the workspace, and never afterwards. */
    @Test fun theActivityIsTheToolThatIsRunningNow() {
        val journal = LiveExecutionJournal()
        assertNull(journal.activity.value)
        journal.waitingApproval("0", "save_to_file")
        assertNull(journal.activity.value)
        journal.started("1", "creative_insight")
        journal.started("2", "read_web_page")
        assertEquals("read_web_page", journal.activity.value)
        journal.finished("2", "read_web_page", false, "x")
        assertEquals("creative_insight", journal.activity.value)
        journal.cancelled("1", "creative_insight")
        assertNull(journal.activity.value)
        journal.started("3", "web_search")
        journal.endObservation()
        assertNull(journal.activity.value)
    }
}
