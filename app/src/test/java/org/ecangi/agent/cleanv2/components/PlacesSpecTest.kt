package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** VIS-10: places inside an answer. */
class PlacesSpecTest {
    private val places = """{"places":[{"name":"المتحف الوطني","address":"بيروت"},{"name":"جبيل"}]}"""

    @Test fun aPlaceIsLookedUpByItsNameAndAddress() {
        val spec = VisualBlock.of(places, "places") as PlacesSpec
        assertEquals(listOf("المتحف الوطني, بيروت", "جبيل"), spec.places.map { it.search })
        assertEquals("- المتحف الوطني, بيروت\n- جبيل", VisualBlock.inWords("```places\n$places\n```"))
    }

    @Test fun aBrokenBlockStaysCode() {
        listOf("x", """{"places":[]}""", """{"places":[{"name":" "}]}""").forEach { assertNull(it, PlacesSpec.parse(it)) }
    }
}
