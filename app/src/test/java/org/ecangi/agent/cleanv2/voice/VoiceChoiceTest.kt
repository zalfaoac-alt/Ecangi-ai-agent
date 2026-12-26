package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class VoiceChoiceTest {
    @Test fun eachVoiceHasItsPlaceAndZeroIsThePhonesOwn() {
        val names = listOf("ar-a", "ar-b")
        assertEquals(listOf(1, 2), names.map { VoiceChoice.place(names, it) })
        assertEquals(0, VoiceChoice.place(names, null))
        assertEquals("a removed voice goes back to the phone's own", 0, VoiceChoice.place(names, "gone"))
        assertEquals(0, VoiceChoice.place(emptyList(), null))
        assertEquals(emptyList<String>(), VoiceChoice.local(null, "ar"))
    }

    private class Phone(
        val all: List<PhoneVoice>, var now: PhoneVoice?, val refused: Set<String> = emptySet(),
        val lies: Boolean = false, val knows: Boolean = true
    ) : VoiceSwitch {
        val asked = mutableListOf<String>()
        override fun language(tag: String) = knows
        override fun voices() = all
        override fun set(name: String): Boolean {
            asked += name
            if (name in refused) return lies
            now = all.first { it.name == name }
            return true
        }
        override fun active() = now
    }

    private fun voice(name: String, lang: String = "ar", network: Boolean = false, installed: Boolean = true) =
        PhoneVoice(name, Locale(lang), network, installed)
    private val net = voice("net", network = true)
    private val one = voice("one")
    private val two = voice("two")
    private fun Phone.settle(saved: String? = null, exact: Boolean = false) =
        VoiceChoice.settle(this, "ar", saved, exact)

    @Test fun aRefusedLocalVoiceNeverLeavesTheNetworkVoiceReading() {
        assertFalse(Phone(listOf(net, one), net, refused = setOf("one")).settle())
        assertFalse(Phone(listOf(net, one), net, refused = setOf("one")).settle(saved = "one"))
        assertFalse("says yes, stays on the network",
            Phone(listOf(net, one), net, setOf("one"), lies = true).settle("one"))
    }

    @Test fun noVoiceOrAWrongOneMeansNoReading() {
        assertFalse(Phone(emptyList(), null).settle())
        assertFalse(Phone(listOf(net), net).settle())
        assertFalse(Phone(emptyList(), voice("x", installed = false)).settle())
        assertFalse(Phone(emptyList(), voice("x", lang = "en")).settle())
        assertFalse(Phone(listOf(one), one, knows = false).settle())
    }

    @Test fun aLocalVoiceIsSetAndReadBack() {
        val phone = Phone(listOf(net, one, two), net)
        assertTrue(phone.settle())
        assertEquals("one", phone.now?.name)
        assertTrue(phone.settle("two"))
        assertEquals("two", phone.now?.name)
        val own = Phone(listOf(one, two), two)
        assertTrue(own.settle())
        assertEquals("the phone's own voice stays when it is safe", emptyList<String>(), own.asked)
    }

    @Test fun anotherLocalVoiceStandsInExceptWhenHeIsChoosing() {
        val phone = Phone(listOf(net, one, two), net, refused = setOf("one"))
        assertFalse(phone.settle("one", exact = true))
        assertTrue(phone.settle("one"))
        assertEquals("two", phone.now?.name)
    }
}
