package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineExtrasTest {
    @Test fun markdownLinkBecomesALink() {
        val nodes = MarkdownLite.inline("see [site](https://example.com/a) now")
        assertTrue(nodes.any { it == MarkdownLite.Link("site", "https://example.com/a") })
    }

    @Test fun citationMarkersAreStillCitations() {
        assertTrue(MarkdownLite.inline("fact [1]").any { it == MarkdownLite.Cite(1) })
    }

    @Test fun strikeAndUnderlineAreRecognised() {
        assertTrue(MarkdownLite.inline("~~old~~").single() is MarkdownLite.Strike)
        assertTrue(MarkdownLite.inline("<u>key</u>").single() is MarkdownLite.Underline)
    }

    @Test fun moneyIsNotMathButAFormulaIs() {
        assertNull(InlineExtras.richAt("\$5 and \$10", 0, MarkdownLite::inline))
        assertTrue(MarkdownLite.inline("\$x^2 + 1\$").single() is MarkdownLite.Math)
    }

    @Test fun listNestingFollowsIndentation() {
        assertEquals(0, InlineExtras.indentOf("- a"))
        assertEquals(1, InlineExtras.indentOf("  - b"))
        assertEquals(3, InlineExtras.indentOf("            - deep"))
    }

    @Test fun nestedBulletsKeepTheirLevels() {
        val list = MarkdownLite.parse("- a\n  - b\n- c").single() as MarkdownLite.BulletList
        assertEquals(listOf(0, 1, 0), list.indents)
    }

    @Test fun quoteChecklistAndCodeLanguageAreParsed() {
        val blocks = MarkdownLite.parse("> quoted\n\n- [x] done\n- [ ] todo\n\n```kotlin\nval a = 1\n```")
        assertTrue(blocks[0] is MarkdownLite.Quote)
        val list = blocks[1] as MarkdownLite.BulletList
        assertEquals(MarkdownLite.Check(true), list.items[0].first())
        assertEquals(MarkdownLite.Check(false), list.items[1].first())
        assertEquals("kotlin", (blocks[2] as MarkdownLite.CodeBlock).lang)
    }

    @Test fun plainTextShowsCheckBoxesAndFormulas() {
        assertEquals("☑ done", MarkdownLite.plain("- [x] done").removePrefix("• "))
        assertEquals("x² + 1", MarkdownLite.plain("\$x^2 + 1\$"))
    }
}
