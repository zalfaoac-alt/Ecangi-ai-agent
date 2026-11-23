package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.ChatAnswerAssembler.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatAnswerAssemblerTest {
    private val none = CitedAnswerVerifier.QuoteCheck { _, _ -> "unknown_source" }

    @Test fun plainProseWithoutToolsIsShownAsGeneralAnswer() {
        val out = ChatAnswerAssembler.assemble("I can search the web and read pages for you.", false, none)
        val r = (out as Outcome.Verified).result
        assertEquals(CitedAnswerVerifier.Mode.CHAT, r.mode)
        assertTrue(r.segments.all { it.status == CitedAnswerVerifier.Status.PLAIN })
    }

    @Test fun brokenJsonIsNeverShownRaw() {
        assertEquals(Outcome.Failed("json_parse_failed"),
            ChatAnswerAssembler.assemble("{\"mode\":\"chat\",\"answer\":", false, none))
    }

    @Test fun legacyArrayGoesToExistingPath() {
        val raw = "[{\"text\":\"a\",\"quote\":null,\"sourceId\":null}]"
        assertEquals(Outcome.Legacy(raw), ChatAnswerAssembler.assemble(raw, true, none))
    }

    @Test fun emptyReplyFails() {
        assertEquals(Outcome.Failed("empty_response"), ChatAnswerAssembler.assemble("  ", false, none))
    }

    @Test fun proseAfterResearchStillFlagsUncitedNumbers() {
        val r = (ChatAnswerAssembler.assemble("Beirut has 2.4 million people.", true, none) as Outcome.Verified).result
        assertEquals(CitedAnswerVerifier.Status.UNVERIFIED, r.segments.single().status)
    }
}
