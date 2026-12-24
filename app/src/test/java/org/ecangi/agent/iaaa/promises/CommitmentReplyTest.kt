package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class CommitmentReplyTest {
    private fun one(body: String) = CommitmentReply.rows("""{"rows":[$body]}""", "rows").single()

    @Test fun valuesAreReadAndWrongOnesAreAbsent() {
        val reply = one("""{"a":" x ","n":null,"d":"2026-12-25","bad":"soon","ids":["1","",3],"k":"weekly"}""")
        assertEquals("x", reply.text("a"))
        assertEquals("", reply.text("n"))
        assertEquals("", reply.text("missing"))
        assertEquals(LocalDate.of(2026, 12, 25), reply.date("d"))
        assertNull(reply.date("bad"))
        assertEquals(setOf("1"), reply.texts("ids"))
        assertEquals(CommitmentRepeat.WEEKLY, reply.choice("k", CommitmentRepeat.entries))
        assertNull(reply.choice("a", CommitmentRepeat.entries))
    }

    @Test fun aWrongShapeIsAnError() {
        listOf("nonsense {", "[]", """{"other":[]}""", """{"rows":["text"]}""").forEach { body ->
            assertThrows(IllegalArgumentException::class.java) { CommitmentReply.rows(body, "rows") }
        }
        assertEquals(0, CommitmentReply.rows("```json\n{\"rows\":[]}\n```", "rows").size)
    }

    @Test fun onlyWordsThatAreReallyThereCount() {
        assertEquals("by Friday", CommitmentReply.verbatim("by  Friday", "I will send it by\nFriday."))
        assertEquals("", CommitmentReply.verbatim("by Monday", "I will send it by Friday."))
        assertEquals("", CommitmentReply.verbatim("", "anything"))
        assertEquals("", CommitmentReply.verbatim("a".repeat(201), "a".repeat(300)))
    }
}
