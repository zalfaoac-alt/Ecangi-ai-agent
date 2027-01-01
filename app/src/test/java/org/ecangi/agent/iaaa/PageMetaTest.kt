package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C5.1 (helper level): a page's declared identity is kept as written; nothing is guessed; the content hash is
 * unchanged. */
class PageMetaTest {
    private val html = """<html lang="fr"><head><title>Loi de finances 2025</title>
        <meta property="og:site_name" content="Légifrance"><meta name="author" content="Ministère de l'Économie">
        <meta property="article:published_time" content="2025-01-15T08:00:00Z">
        <meta property="article:modified_time" content="2025-03-02">
        <link rel="canonical" href="https://www.legifrance.gouv.fr/loi/2025-1"></head>
        <body><article><p>Le taux est fixé à 5,5 %.</p></article></body></html>"""

    @Test fun theDeclaredIdentityIsKept() {
        val r = HtmlTextExtractor.extract(html, true)
        assertEquals("fr", r.meta["language"])
        assertEquals("Loi de finances 2025", r.meta["title"])
        assertEquals("Légifrance", r.meta["publisher"])
        assertEquals("Ministère de l'Économie", r.meta["author"])
        assertEquals("2025-01-15T08:00:00Z", r.meta["published"])
        assertEquals("2025-03-02", r.meta["modified"])
        assertEquals("https://www.legifrance.gouv.fr/loi/2025-1", r.meta["canonical"])
        assertEquals("the hash still covers the text only", SourceLedger.sha256(r.text), r.contentHash)
        assertFalse("the head is not page text", r.text.contains("Légifrance"))
    }

    @Test fun nothingIsInventedWhenThePageDeclaresNothing() {
        val r = HtmlTextExtractor.extract("<html><body><p>Plain page text without any metadata.</p></body></html>",
            true)
        assertTrue(r.meta.isEmpty())
        assertTrue(HtmlTextExtractor.extract("plain text", false).meta.isEmpty())
    }

    @Test fun theLedgerKeepsTheIdentityBesideTheSource() {
        val ledger = SourceLedger(java.nio.file.Files.createTempDirectory("ledger").toFile())
        val r = HtmlTextExtractor.extract(html, true)
        val e = ledger.record(SafePublicPageFetcher.Page("https://www.legifrance.gouv.fr/loi/2025-1", true, 200, r.text,
            contentLength = r.contentLength, contentHash = r.contentHash, meta = r.meta))!!
        assertEquals("written and read back", "2025-01-15T08:00:00Z",
            ledger.list().single { it.sourceId == e.sourceId }.meta["published"])
    }
}
