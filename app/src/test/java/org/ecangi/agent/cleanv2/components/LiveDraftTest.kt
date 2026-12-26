package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveDraftTest {
    @Test fun everyParagraphIsItsOwnBlockAndNothingIsCut() {
        val text = (1..300).joinToString("\n\n") { "Paragraph $it" }
        assertEquals((1..300).map { "Paragraph $it" }, LiveDraft.blocks(text))
    }

    @Test fun onlyTheLastBlockChangesWhileTheTextGrows() {
        val before = LiveDraft.blocks("# Title\n\nFirst\n\nSec")
        val after = LiveDraft.blocks("# Title\n\nFirst\n\nSecond one")
        assertEquals(before.dropLast(1), after.dropLast(1))
        assertEquals(listOf("# Title", "First", "Second one"), after)
    }

    @Test fun codeWithEmptyLinesAndTheRestOfAListItemStayTogether() {
        assertEquals(listOf("```kotlin\na\n\nb\n```", "after"), LiveDraft.blocks("```kotlin\na\n\nb\n```\n\nafter"))
        assertEquals(listOf("- item\n\n  more of it", "end"), LiveDraft.blocks("- item\n\n  more of it\n\nend"))
        assertEquals(listOf("```\nstill\n\nopen"), LiveDraft.blocks("```\nstill\n\nopen"))
    }

    @Test fun nothingWrittenYetIsNothing() = assertEquals(emptyList<String>(), LiveDraft.blocks("\n \n"))
}
