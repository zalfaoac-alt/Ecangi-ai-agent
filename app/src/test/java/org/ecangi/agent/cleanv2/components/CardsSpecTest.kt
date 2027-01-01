package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** VIS-05, VIS-06: cards and indicators inside an answer. */
class CardsSpecTest {
    private val cards = """{"title":"المستودع","cards":[{"label":"زيت","value":"1200","note":"ليتر"},{"label":"أصناف","value":"14"}]}"""

    @Test fun cardsKeepTheirNumbersAndNotes() {
        val spec = VisualBlock.of(cards, "cards") as CardsSpec
        assertEquals(listOf("زيت: 1200 (ليتر)", "أصناف: 14"), spec.cards.map { it.inWords() })
        assertEquals("المستودع\n- زيت: 1200 (ليتر)\n- أصناف: 14", VisualBlock.inWords("```cards\n$cards\n```"))
    }

    @Test fun aBrokenBlockStaysCode() {
        val many = (0..CardsSpec.MAX_CARDS).joinToString(",") { """{"label":"$it","value":"1"}""" }
        listOf("x", """{"cards":[]}""", """{"cards":[{"label":"a","value":""}]}""", """{"cards":[$many]}""")
            .forEach { assertNull(it, CardsSpec.parse(it)) }
    }
}
