package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.provider.ProviderMode
import org.junit.Assert.assertTrue
import org.junit.Test

/** The menu itself runs on the emulator (ProviderModeAcceptanceTest); here only that no choice lacks its words. */
class ProviderModeMenuTest {
    @Test fun everyChoiceHasWordsOfItsOwn() {
        val words = ProviderMode.choices.mapNotNull(ModeText::of).flatMap { listOf(it.label, it.help) }
        assertTrue(words.size == 2 * ProviderMode.choices.size && words.toSet().size == words.size)
    }
}
