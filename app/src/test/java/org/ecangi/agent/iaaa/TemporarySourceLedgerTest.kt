package org.ecangi.agent.iaaa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import org.ecangi.agent.iaaa.selfcheck.AuditDecision
import org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry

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
        val afterDeletion = file.readBytes()
        assertArrayEquals(bytes, afterDeletion)
        val rule = AuditRuleRegistry.evaluate(26, AuditRuleRegistry.Case(setOf(AuditRuleRegistry.When.SESSION), true,
            AuditRuleRegistry.Proof.SessionIsolation(bytes.contentEquals(afterDeletion),
                org.ecangi.agent.cleanv2.TemporaryChat.permitsTool("remember"),
                privateReadPersisted = SourceLedger(folder, memoryOnly = true).list().isNotEmpty())))
        assertEquals(AuditDecision.Verdict.PASS, rule.verdict)
    }
}
