package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.junit.Assert.assertEquals
import org.junit.Test

class FactListTest {
    private fun fact(id: String, text: String, project: String = "", old: List<String> = emptyList()) =
        FactStore.Fact(id, text,
        FactStore.Kind.FACT, 0, 0, old.map { FactStore.Version(it, 0) }, project = project)
    private val facts = listOf(fact("1", "يحب القهوة"), fact("2", "Lives in Tripoli", old = listOf("Lives in Beirut")),
        fact("3", "The deadline is Friday", project = "المستودع"))

    private fun found(words: String) = FactList.matching(facts, words).map { it.id }

    @Test fun everyFactIsFoundByItsWordsEarlierWordingOrProject() {
        assertEquals(listOf("1"), found("القَهوة"))
        assertEquals("letters in any case", listOf("2"), found("tripoli LIVES"))
        assertEquals("an earlier wording", listOf("2"), found("beirut"))
        assertEquals(listOf("3"), found("المستودع"))
        assertEquals("all his words, not any of them", emptyList<String>(), found("القهوة beirut"))
        assertEquals(listOf("1", "2", "3"), found("  "))
    }
}
