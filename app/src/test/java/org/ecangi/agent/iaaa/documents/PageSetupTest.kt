package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PageSetupTest {
    private fun page(json: String) = PageSetup.of(JSONObject(json))

    @Test fun thePaperHeAskedForIsTheOneUsed() {
        assertEquals(595 to 842, page("{}").let { it.width to it.height })
        assertEquals(595 to 420, page("""{"page":{"size":"a5","orientation":"landscape"}}""").let { it.width to it.height })
        assertEquals(PageSetup.Paper.LETTER, page("""{"page":{"size":"Letter"}}""").paper)
    }

    @Test fun anUnknownPaperIsRefusedNotReplaced() {
        assertThrows(IllegalArgumentException::class.java) { page("""{"page":{"size":"B7"}}""") }
        assertThrows(IllegalArgumentException::class.java) { page("""{"page":{"orientation":"upside"}}""") }
    }
}
