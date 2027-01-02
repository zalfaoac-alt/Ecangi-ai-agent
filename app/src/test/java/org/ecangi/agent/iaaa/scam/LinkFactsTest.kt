package org.ecangi.agent.iaaa.scam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkFactsTest {
    private fun one(text: String) = LinkFacts.links(text).single()

    @Test fun aNameDrawnLikeAnotherIsShownForWhatItIs() {
        val l = one("ادخل إلى https://раypal.com/login الآن")
        assertEquals("paypal.com", l.looksLike)
        assertTrue(l.host.startsWith("xn--"))
        assertTrue(l.signs.any { "different alphabets" in it })
        assertEquals("the same when it is written in its coded form", "paypal.com", one("https://${l.host}/x")
            .looksLike)
    }

    @Test fun theRealSiteStandsAfterTheAtAndBeforeThePath() {
        val l = one("http://www.bankaudi.com.lb@evil.example:8080/a?next=https://bankaudi.com.lb")
        assertEquals("evil.example", l.host)
        assertEquals(4, l.signs.size)
    }

    @Test fun anArabicNameIsNotATrickByItself() {
        val l = one("http://موقع.شبكة")
        assertNull(l.looksLike)
        assertTrue(l.signs.none { "alphabets" in it })
    }

    @Test fun aNumberAndAManyPartedNameAreNamed() {
        assertTrue(one("http://185.12.9.4/pay").signs.any { "bare number" in it })
        assertTrue(one("https://dhl.com.track.parcel.info-pay.top/x").signs.any { "many parts" in it })
        assertEquals(listOf("info-pay.top", "parcel.info-pay.top"),
            LinkFacts.registered("dhl.com.track.parcel.info-pay.top"))
        assertEquals(emptyList<String>(), LinkFacts.registered("185.12.9.4"))
    }

    @Test fun linksAreFoundWithoutHttpAndPlainWordsAreNot() {
        assertEquals(listOf("bit.ly", "example.com"), LinkFacts.links("bit.ly/3xYz, ثم example.com. شكراً.")
            .map { it.host })
        assertEquals(emptyList<LinkFacts.Link>(), LinkFacts.links("السعر 3.5 دولار. تمام"))
    }
}
