package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.cite.MarkdownLite
import org.junit.Assert.assertEquals
import org.junit.Test

class RichExtrasTest {
    private fun laid(md: String): LaidText {
        val block = MarkdownLite.parse(md).first() as MarkdownLite.Paragraph
        return layoutInlines(block.inlines, "u", "d")
    }

    @Test fun strikeUnderlineAndLinkBecomeRuns() {
        val l = laid("~~old~~ and [site](https://a.example) and <u>mark</u>")
        assertEquals(listOf(RunKind.STRIKE, RunKind.LINK, RunKind.UNDERLINE), l.runs.map { it.kind })
        assertEquals("https://a.example", l.runs[1].url)
        assertEquals("old and site and mark", l.text)
    }

    @Test fun plainAddressesAreLinkedWithoutTrailingPunctuation() {
        val found = RichExtras.rawLinks(laid("see https://a.example/x, now"))
        assertEquals("https://a.example/x", found.single().second)
    }

    @Test fun anAddressInsideALinkIsNotLinkedTwice() {
        assertEquals(0, RichExtras.rawLinks(laid("[https://a.example](https://a.example)")).size)
    }

    @Test fun checklistItemsHaveCheckboxesAndNoBullet() {
        val list = MarkdownLite.parse("- [x] done\n- [ ] todo").first() as MarkdownLite.BulletList
        assertEquals("", RichExtras.markerOf(list, 0, list.items[0]))
        assertEquals("☑ done", layoutInlines(list.items[0], "u", "d").text)
        assertEquals("☐ todo", layoutInlines(list.items[1], "u", "d").text)
    }

    @Test fun nestedItemsGetTheirLevelAndNumbersKeepCounting() {
        val list = MarkdownLite.parse("- a\n  - b\n- c").first() as MarkdownLite.BulletList
        assertEquals(listOf(0, 1, 0), list.items.indices.map { RichExtras.levelOf(list, it) })
        val ordered = MarkdownLite.parse("3. x\n4. y").first() as MarkdownLite.OrderedList
        assertEquals("4.", RichExtras.markerOf(ordered, 1, ordered.items[1]))
    }
}
