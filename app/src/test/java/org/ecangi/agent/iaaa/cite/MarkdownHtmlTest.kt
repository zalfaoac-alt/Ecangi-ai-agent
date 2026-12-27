package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TXT-24: a copied answer keeps its form where the other application accepts it. */
class MarkdownHtmlTest {
    @Test fun headingsListsAndBoldKeepTheirForm() {
        val html = MarkdownHtml.of("# Title\n\nA **bold** word\n\n- one\n- two\n\n3. three", rtl = false)
        assertEquals("<div dir=\"ltr\"><h1>Title</h1><p>A <b>bold</b> word</p><ul><li>one</li><li>two</li></ul>" +
            "<ol start=\"3\"><li>three</li></ol></div>", html)
    }

    @Test fun aTableStaysATableAndArabicGoesRightToLeft() {
        val html = MarkdownHtml.of("| المنتج | السعر |\n|---|---|\n| زيت | 9 |", rtl = true)
        assertTrue(html.startsWith("<div dir=\"rtl\"><table"))
        assertTrue(html.contains("<tr><th>المنتج</th><th>السعر</th></tr><tr><td>زيت</td><td>9</td></tr>"))
    }

    @Test fun wordsAreNeverReadAsCodeAndInnerMarksStayOut() {
        val html = MarkdownHtml.of("a < b & \"c\" [1]" + MarkdownLite.FLAG_UNVERIFIED +
            "\n\n```\n<script>x</script>\n```", rtl = false)
        assertTrue(html.contains("a &lt; b &amp; &quot;c&quot;"))
        assertTrue(html.contains("<pre>&lt;script&gt;x&lt;/script&gt;</pre>"))
        assertFalse(html.contains("[1]"))
        assertFalse(html.contains(MarkdownLite.FLAG_UNVERIFIED))
    }

    @Test fun aListInsideAListStaysInsideItsItem() {                          // TXT-24, TXT-09
        fun html(text: String) = MarkdownHtml.of(text, false).removePrefix("<div dir=\"ltr\">").removeSuffix("</div>")
        assertEquals("<ul><li>root<ul><li>child</li></ul></li><li>next</li></ul>", html("- root\n  - child\n- next"))
        assertEquals("<ol start=\"1\"><li>a<ol><li>b<ol><li>c</li></ol></li></ol></li><li>d</li></ol>",
            html("1. a\n  1. b\n    1. c\n2. d"))
        assertEquals("<ul><li>a</li><li>b</li></ul>", html("- a\n- b"))
    }
}
