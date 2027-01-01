package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintAnswerTest {
    @Test fun everySpecialCharacterIsEscaped() =
        assertEquals("&lt;b&gt;&amp;&quot;&#39;", PrintAnswer.escape("<b>&\"'"))

    @Test fun thePageCarriesTheTitleAndTextButNoLiveMarkup() {
        val page = PrintAnswer.page("T <1>", "<script>alert(1)</script> مرحبا")
        assertTrue(page.contains("<h1>T &lt;1&gt;</h1>"))
        assertTrue(page.contains("&lt;script&gt;alert(1)&lt;/script&gt; مرحبا"))
        assertFalse(page.contains("<script>"))
        assertTrue(page.contains("dir=\"auto\""))
    }
}
