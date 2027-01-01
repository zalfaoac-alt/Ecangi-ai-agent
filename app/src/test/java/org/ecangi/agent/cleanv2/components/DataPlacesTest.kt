package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.governance.Reidentification
import org.ecangi.agent.iaaa.governance.PrivateValues
import org.ecangi.agent.iaaa.governance.PrivacyRecord
import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.provider.ProviderMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PRC-01, PRC-02: the words follow the service and the mode in use. */
class DataPlacesTest {
    private fun first(mode: ProviderMode) = speaking("en") { DataPlaces.worked(mode, "DeepSeek / x", false).first() }

    @Test fun theServiceInUseIsNamed() {
        assertTrue(first(ProviderMode.AUTO).contains("DeepSeek / x"))
        assertTrue(first(ProviderMode.PAID_ONLY).contains("DeepSeek / x only"))
        assertFalse(first(ProviderMode.FREE_ONLY).contains("DeepSeek"))
    }

    @Test fun strictLocalModeSaysTheOutsideServicesAreOff() {
        fun last(strict: Boolean) = speaking("en") { DataPlaces.worked(ProviderMode.AUTO, "m", strict).last() }
        assertTrue(last(true).contains("off"))
        assertFalse(last(false).contains("off"))
    }

    @Test fun heReadsWhatWasHiddenInTheLastMessage() = speaking("en") {
        assertTrue("No message" in DataPlaces.hidden(PrivacyRecord.State()).last())
        val after = PrivacyRecord.State(requests = 2, last = mapOf(PrivateValues.Kind.CARD to 1))
        assertTrue("card numbers (1)" in DataPlaces.hidden(after).last())
        assertTrue("nothing of this kind" in DataPlaces.hidden(after.copy(last = emptyMap())).last())
    }

    @Test fun hidingNumbersIsNeverCalledAnonymous() = speaking("en") {
        val lines = DataPlaces.recognised(PrivacyRecord.State(requests = 1, clues = setOf(Reidentification.Clue.NAME)))
        assertTrue("does not make you anonymous" in lines[0])
        assertTrue("high" in lines[1] && "your name" in lines[2])
        assertFalse("nothing was sent, so nothing is judged", DataPlaces.recognised(PrivacyRecord.State()).size > 1)
    }
}
