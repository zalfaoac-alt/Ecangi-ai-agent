package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.cite.CodeHighlight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CodeBlockViewTest {
    @Test fun labelsFollowTheOwnersLanguage() {
        assertEquals("نسخ الكود", CodeBlockView.copy("ar"))
        assertEquals("Copier le code", CodeBlockView.copy("fr"))
        assertEquals("Code copied", CodeBlockView.copied("en"))
    }

    @Test fun everyTokenKindHasItsOwnColour() {
        val colours = CodeHighlight.Kind.values().map { CodeBlockView.colorOf(it) }
        assertEquals(colours.size, colours.toSet().size)
        val keyword = CodeBlockView.colorOf(CodeHighlight.Kind.KEYWORD)
        assertNotEquals(keyword, CodeBlockView.colorOf(CodeHighlight.Kind.STRING))
    }
}
