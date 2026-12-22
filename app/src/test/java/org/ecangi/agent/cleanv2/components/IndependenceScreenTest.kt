package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.provider.ModelExam
import org.junit.Assert.assertEquals
import org.junit.Test

class IndependenceScreenTest {
    @Test fun everyExamResultHasItsOwnExplanation() {
        val texts = ModelExam.Result.values().map(::examText)
        assertEquals(texts.size, texts.toSet().size)
    }
}
