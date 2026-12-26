package org.ecangi.agent.cleanv2.components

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
}
