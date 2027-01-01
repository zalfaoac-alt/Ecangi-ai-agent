package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Test

class CodeHighlightTest {
    @Test fun keywordsStringsNumbersAndCommentsAreFound() {
        val code = "val a = \"hi\" // note\nreturn 42"
        val kinds = CodeHighlight.spans(code).map { it.kind }
        assertEquals(
            listOf(CodeHighlight.Kind.KEYWORD, CodeHighlight.Kind.STRING, CodeHighlight.Kind.COMMENT,
                CodeHighlight.Kind.KEYWORD, CodeHighlight.Kind.NUMBER), kinds
        )
    }

    @Test fun plainIdentifiersAreNotHighlighted() {
        assertEquals(emptyList<CodeHighlight.Span>(), CodeHighlight.spans("total + count"))
    }
}
