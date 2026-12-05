package org.ecangi.agent.iaaa

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TemporarySourceLedgerTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aTemporaryLedgerCannotReadOrReplaceThePersistentLedger() {
        val folder = tmp.root
        val persistent = SourceLedger(folder)
        fun page(text: String) = SafePublicPageFetcher.Page("https://example.test/fixture", true, 200, text,
            contentLength = text.length, contentHash = SourceLedger.sha256(text))
        val original = requireNotNull(persistent.record(page("Persistent")))
        val file = File(folder, "source_ledger.json")
        val bytes = file.readBytes()
        val temporary = SourceLedger(folder, memoryOnly = true)
        assertTrue(temporary.list().isEmpty())
        val record = requireNotNull(temporary.record(page("Temporary")))
        assertEquals(record, temporary.list().single())
        assertTrue(SourceLedger(folder, memoryOnly = true).list().isEmpty())
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(original, persistent.list().single())
        assertTrue(temporary.delete(record.sourceId))
        assertArrayEquals(bytes, file.readBytes())
    }
}
