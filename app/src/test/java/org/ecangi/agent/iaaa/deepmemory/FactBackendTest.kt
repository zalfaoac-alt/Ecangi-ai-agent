package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FactBackendTest {
    @Test fun everyIndexQuestionIsParameterisedExceptTheTwoWholeColumnOnes() {
        assertEquals("id = ?", FactIndex.ID.where)
        assertEquals("norm = ?", FactIndex.NORM.where)
        assertTrue(FactIndex.values().all { it.where.contains("?") })
    }

    @Test fun byIdAndWithNormAskTheMatchingQuestion() {
        val asked = mutableListOf<FactIndex>()
        val backend = object : FactBackend {
            override val damaged: String? = null
            override fun healthy() = true
            override fun matching(by: FactIndex, value: String): List<FactStore.Fact> { asked += by; return emptyList() }
            override fun search(match: String, limit: Int) = emptyList<FactStore.Fact>()
            override fun count() = 0L
            override fun scan(each: (FactStore.Fact) -> Unit) {}
            override fun write(upserts: List<FactStore.Fact>, removed: List<String>) {}
        }
        backend.byId("x")
        backend.withNorm("y")
        assertEquals(listOf(FactIndex.ID, FactIndex.NORM), asked)
    }
}
