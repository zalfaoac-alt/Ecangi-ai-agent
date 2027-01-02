package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner's choice (Dec 10 2026): the file a reply made is shown inside that reply and survives a restart. */
class OutputsInReplyTest {
    private fun saved(name: String) = ToolExecutionRecord("f-$name", "save_to_file", true,
        """{"saved":true,"filename":"$name","bytes":120,"readBack":true}""")

    @Test fun onlyReallySavedFilesTravelWithTheReply() {
        val failed = ToolExecutionRecord("x", "save_to_file", false, "TOOL_FAILED:IllegalArgumentException")
        val notSaved = ToolExecutionRecord("y", "save_to_file", true, """{"saved":false,"filename":"b.pdf","bytes":0}""")
        val reply = ChatTurn.Reply(ChatMessage("assistant", "تم."), null, null)
        val out = ActionHonesty.withOutputs(reply, listOf(saved("ملاحظاتي.pdf"), failed, notSaved))
        assertEquals(listOf("agent_outputs/ملاحظاتي.pdf"), out.message.outputs)
        assertTrue(ActionHonesty.withOutputs(reply, listOf(failed)).message.outputs.isEmpty())
    }

    @Test fun outputsAreKeptInChatHistory() {
        val msg = ChatMessage("assistant", "تم.", 1L, outputs = listOf("ملاحظاتي.pdf", "plan.docx"))
        val back = ChatHistoryManager.deserialize(ChatHistoryManager.serialize(
            listOf(ChatSession("s", "t", listOf(msg), 1L))))
        assertEquals(listOf("ملاحظاتي.pdf", "plan.docx"), back.single().messages.single().outputs)
    }

    /** Owner's phone test, Dec 11 2026: record ids leaked into the answer. */
    @Test fun recordIdsNeverReachTheOwner() {
        val leaked = "لونك المفضّل هو الأزرق (المعرّف: 0256957f-58e6-4e42-8f50-1d69f801ad3e). وسجل آخر " +
            "fact:60e7cb9c-d5c1-4470-911f-d1b267a4487a هنا."
        val clean = ActionHonesty.withoutIds(leaked)
        assertEquals("لونك المفضّل هو الأزرق. وسجل آخر هنا.", clean)
        assertEquals("بلا معرّفات.", ActionHonesty.withoutIds("بلا معرّفات."))
    }

    @Test fun anActionReplyCarriesNoGeneralAnswerLabel() {
        val reply = ChatTurn.Reply(ChatMessage("assistant", "تم.", unverifiedLabel = "إجابة عامة"), null, null)
        assertEquals(null, ActionHonesty.withOutputs(reply, listOf(saved("a.docx"))).message.unverifiedLabel)
        assertEquals("إجابة عامة", ActionHonesty.withOutputs(reply, emptyList()).message.unverifiedLabel)
    }

    /** Owner's test, Dec 11 2026: short record names leaked as well. */
    @Test fun shortRecordNamesNeverReachTheOwner() {
        assertEquals("أخوك سامي يعمل في أكمي.", ActionHonesty.withoutIds(
            "أخوك سامي يعمل في أكمي (السجل note:9e893799)."))
        assertEquals("نسخة ثانية هنا.", ActionHonesty.withoutIds("نسخة ثانية fact:d607cbbc هنا."))
        assertEquals("note: buy milk", ActionHonesty.withoutIds("note: buy milk"))
    }
}
