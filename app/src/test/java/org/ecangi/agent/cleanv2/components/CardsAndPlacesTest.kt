package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** VIS-05, VIS-06, VIS-10: cards, indicators and places inside an answer. */
class CardsAndPlacesTest {
    private val cards = """{"title":"المستودع","cards":[{"label":"زيت","value":"1200","note":"ليتر"},{"label":"أصناف","value":"14"}]}"""
    private val places = """{"places":[{"name":"المتحف الوطني","address":"بيروت"},{"name":"جبيل"}]}"""

    @Test fun cardsKeepTheirNumbersAndNotes() {
        val spec = VisualBlock.of(cards, "cards") as CardsSpec
        assertEquals(listOf("زيت: 1200 (ليتر)", "أصناف: 14"), spec.cards.map { it.inWords() })
        assertEquals("المستودع\n- زيت: 1200 (ليتر)\n- أصناف: 14", VisualBlock.inWords("```cards\n$cards\n```"))
    }

    @Test fun aPlaceIsLookedUpByItsNameAndAddress() {
        val spec = VisualBlock.of(places, "places") as PlacesSpec
        assertEquals(listOf("المتحف الوطني, بيروت", "جبيل"), spec.places.map { it.search })
        assertEquals("- المتحف الوطني, بيروت\n- جبيل", VisualBlock.inWords("```places\n$places\n```"))
    }

    @Test fun aBrokenBlockStaysCode() {
        val many = (0..CardsSpec.MAX_CARDS).joinToString(",") { """{"label":"$it","value":"1"}""" }
        listOf("x", """{"cards":[]}""", """{"cards":[{"label":"a","value":""}]}""", """{"cards":[$many]}""")
            .forEach { assertNull(it, CardsSpec.parse(it)) }
        listOf("x", """{"places":[]}""", """{"places":[{"name":" "}]}""").forEach { assertNull(it, PlacesSpec.parse(it)) }
    }
}
