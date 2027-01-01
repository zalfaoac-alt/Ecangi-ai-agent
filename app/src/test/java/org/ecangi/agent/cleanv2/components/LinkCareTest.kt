package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.components.LinkCare.Doubt
import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** SEC-18: a doubtful address is shown to him before it opens. */
class LinkCareTest {
    @Test fun aPlainEncryptedAddressOpensAtOnce() {
        assertNull(LinkCare.doubt("https://www.example.org/a/b?q=1"))
        assertNull(LinkCare.doubt("https://example.org:8443"))
    }

    @Test fun eachKnownTrickIsNamed() {
        assertEquals(Doubt.NOT_ENCRYPTED, LinkCare.doubt("http://example.org"))
        assertEquals(Doubt.HIDDEN_NAME, LinkCare.doubt("https://mybank.com@evil.example/login"))
        assertEquals(Doubt.LOOKALIKE_LETTERS, LinkCare.doubt("https://xn--pple-43d.com"))
        assertEquals(Doubt.LOOKALIKE_LETTERS, LinkCare.doubt("https://\u0430pple.com"))
        assertEquals(Doubt.NUMBER_ADDRESS, LinkCare.doubt("https://192.168.1.7/x"))
        assertEquals(Doubt.APP_FILE, LinkCare.doubt("https://example.org/get/app.APK"))
        assertEquals(Doubt.UNREADABLE, LinkCare.doubt("not a link"))
    }

    @Test fun aLinkThatNamesAnotherSiteShowsTheRealOne() {
        assertEquals("mybank.com (evil.example)", LinkCare.label("mybank.com", "https://evil.example/x"))
        assertEquals("https://www.mybank.com/in", LinkCare.label("https://www.mybank.com/in", "https://mybank.com/in"))
        assertEquals("التقرير", LinkCare.label("التقرير", "https://evil.example/x"))
    }

    @Test fun everyDoubtHasWords() = Doubt.entries.forEach { doubt ->
        assertEquals(speaking("ar") { LinkCare.words(doubt) }.isNotBlank(),
            speaking("en") { LinkCare.words(doubt) }.isNotBlank())
    }
}
