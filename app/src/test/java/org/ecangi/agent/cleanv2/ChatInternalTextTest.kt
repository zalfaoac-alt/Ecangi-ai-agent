package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.deepmemory.MemorySwitch
import org.ecangi.agent.iaaa.provider.BoundMind
import org.ecangi.agent.iaaa.provider.RequestTooLarge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChatInternalTextTest {
    private val latin = Regex("[A-Za-z_]{3,}")
    private fun said(failure: ProviderFailure.Unavailable) = ChatErrorText.forError(failure, "ما رأيك في هذا؟")

    @Test fun innerRefusalsAreToldInHisLanguage() {
        val inner = listOf(BoundMind.Changed(), RequestTooLarge(), ProviderFailure.Unavailable(MemorySwitch.REVOKED),
            ProviderFailure.Unavailable("AUDIT_FIXTURE_STORAGE_UNAVAILABLE"))
        inner.forEach { assertFalse(said(it), latin.containsMatchIn(said(it))) }
        assertTrue(ChatErrorText.forError(RequestTooLarge(), "hello there").startsWith("The conversation or file"))
        assertTrue(ChatErrorText.forError(RequestTooLarge(), "bonjour, analyse l'image").startsWith("La conversation"))
    }

    @Test fun theModelThatWasAskedTwiceNeverLooksLikeAConnectionFault() {
        val text = said(ProviderFailure.Unavailable(
            "Provider request outcome is uncertain; no automatic retry or switch."))
        assertTrue(text, text.contains("لم أكرره"))
    }

    /** Every fixed English refusal written on the way of a request has its sentence, also one that is added later. */
    @Test fun noFixedRefusalOfARequestIsLeftUntold() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "src/main/java/org/ecangi/agent/iaaa") }.first { it.isDirectory }
        val refusal = Regex("(?:Unavailable|BudgetReached)\\((?:[A-Za-z.]+, )?\\s*\"([^\"$]+)\"")
        val found = listOf("provider", "spend", "deepmemory").flatMap {
            File(root, it).walkTopDown().filter(File::isFile) }
            .flatMap { file -> refusal.findAll(file.readText()).map { it.groupValues[1] } }.distinct()
        assertTrue("the scan must see them: $found", found.size >= 10)
        found.forEach { assertFalse("$it -> ${said(ProviderFailure.Unavailable(it))}",
            latin.containsMatchIn(said(ProviderFailure.Unavailable(it)))) }
    }

    @Test fun aSentenceWrittenForHimIsKept() {
        val own = "بلغت ميزانية DeepSeek لهذا الشهر."
        assertEquals(own, said(ProviderFailure.Unavailable(own)))
    }
}
