package org.ecangi.agent.iaaa.council

import org.junit.Assert.assertEquals
import org.junit.Test

class CouncilTextTest {
    @Test fun aCutKeepsWholeCharacters() {
        assertEquals("ab", CouncilText.cut("ab\uD83D\uDE00cd", 3))
        assertEquals("ab\uD83D\uDE00", CouncilText.cut("ab\uD83D\uDE00cd", 4))
        assertEquals("abc", CouncilText.cut("abc", 10))
        assertEquals("", CouncilText.cut("abc", 0))
    }
}
