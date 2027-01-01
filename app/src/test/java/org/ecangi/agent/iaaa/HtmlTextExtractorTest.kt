package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlTextExtractorTest {
    @Test fun largeHeadDoesNotPreventReadingArticle() {
        val head = "<script>window.config='" + "x".repeat(35_000) + "';</script>"
        val html = "<html><head>$head</head><body><article><p>Complete article after head</p></article></body></html>"
        val result = HtmlTextExtractor.extract(html, true)
        assertEquals("Complete article after head", result.text)
        assertEquals(result.text.length, result.contentLength)
        assertFalse(result.truncated)
    }

    @Test fun scriptsStylesTemplatesAndHiddenNavigationAreExcluded() {
        val html = """
            <html><body><main>
            <script>FAKE ARTICLE IN SCRIPT</script>
            <style>.fake { display: none }</style>
            <noscript>Noscript fake content</noscript>
            <template>Template fake content</template>
            <nav>Nav links</nav><header>Header text</header>
            <div hidden>Hidden text</div>
            <div aria-hidden="true">Aria hidden text</div>
            <div style="display: none">Invisible text</div>
            <p class="visually-hidden">Screen-reader navigation</p>
            <p>Real visible article</p>
            </main><footer>Footer text</footer></body></html>
        """.trimIndent()
        val result = HtmlTextExtractor.extract(html, true)
        assertEquals("Real visible article", result.text)
        assertFalse(result.text.contains("FAKE ARTICLE"))
    }

    @Test fun articleHasPriorityOverMainAndBody() {
        val html = """
            <body>Body-only introduction
            <main><p>Main introduction</p>
            <article><h1>Article title</h1><p>Article paragraph</p></article>
            <section>Main sidebar</section></main></body>
        """.trimIndent()
        val result = HtmlTextExtractor.extract(html, true)
        assertEquals("Article title\n\nArticle paragraph", result.text)
        assertFalse(result.text.contains("sidebar"))
        assertFalse(result.text.contains("Main introduction"))
    }

    @Test fun mainHasPriorityOverRoleMainAndBody() {
        val html = "<body><div role='main'>Role text</div><main><p>Main text</p></main><p>Body text</p></body>"
        assertEquals("Main text", HtmlTextExtractor.extract(html, true).text)
    }

    @Test fun roleMainIsSelectedWhenArticleAndMainAreAbsent() {
        val html = "<body><p>Other text</p><div role='main'><p>Chosen role text</p></div></body>"
        assertEquals("Chosen role text", HtmlTextExtractor.extract(html, true).text)
    }

    @Test fun bodyIsUsedAsLastFallback() {
        val html = "<html><body><p>First paragraph</p><p>Second paragraph</p></body></html>"
        assertEquals("First paragraph\n\nSecond paragraph", HtmlTextExtractor.extract(html, true).text)
    }

    @Test fun clipsOnlyExtractedTextAndReportsOriginalLength() {
        val article = "a".repeat(SafePublicPageFetcher.MAX_CHARS + 200)
        val result = HtmlTextExtractor.extract("<article><p>$article</p></article>", true)
        assertEquals(1_000_200, result.contentLength)
        assertEquals(1_000_000, result.text.length)
        assertTrue(result.truncated)
    }

    @Test fun normalizesWhitespaceButPreservesParagraphBreaks() {
        val html = "<article><p> First  and   second </p><p>Third&nbsp;line</p></article>"
        assertEquals("First and second\n\nThird line", HtmlTextExtractor.extract(html, true).text)
    }

    @Test fun plainTextRemainsReadableWithoutHtmlParsing() {
        val result = HtmlTextExtractor.extract("First   plain line\n\nSecond line", false)
        assertEquals("First plain line\n\nSecond line", result.text)
        assertFalse(result.truncated)
        assertEquals(result.text.length, result.contentLength)
    }
}
