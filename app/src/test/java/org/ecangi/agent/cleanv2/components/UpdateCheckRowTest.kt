package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.governance.UpdateCheck.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

/** SEC-22: he is told plainly not to install what is not a proper Eagle file. */
class UpdateCheckRowTest {
    @Test fun aDoubtfulFileIsRefusedInPlainWords() = speaking("ar") {
        val refused = Verdict.entries.filter { "لا تثبّته" in updateWords(it) }.toSet()
        assertEquals(setOf(Verdict.OLDER, Verdict.OTHER_APP, Verdict.OTHER_SIGNER, Verdict.UNREADABLE), refused)
    }
}
