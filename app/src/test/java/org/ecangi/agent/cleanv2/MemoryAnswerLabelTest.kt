package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.VerificationCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemoryAnswerLabelTest {
    private val answer = """{"mode":"chat","answer":"Indigo orchard fixture","citations":[]}"""
    private val found = """{"status":"ok","outcome":"FOUND","entries":[{"key":"fixture","value":"Indigo orchard fixture"}]}"""
    private fun record(output: String = found, success: Boolean = true, name: String = "recall") =
        ToolExecutionRecord("memory-1", name, success, output)

    private fun reply(records: List<ToolExecutionRecord>, question: String = "What did you remember?",
        raw: String = answer) =
        ChatTurn.reply(AgentAnswer(raw, records, 1), AnswerSourceFlow(), { it }, question)

    @Test fun realReceiptLabelsAndPersistsInEncodedResult() {
        val result = reply(listOf(record()), "ماذا تذكرت؟")
        assertEquals("ar", result.cited!!.memorySourceLanguage)
        val session = ChatSession("id", "title", listOf(result.message), 1L)
        val restored = ChatHistoryManager.deserialize(
            ChatHistoryManager.serialize(listOf(session))).single().messages.single()
        assertEquals("ar", VerificationCodec.decode(restored.verification)!!.memorySourceLanguage)
        assertEquals("en", reply(listOf(record())).cited!!.memorySourceLanguage)
        assertEquals("fr", reply(listOf(record()), "Quel est le contenu de ma note ?").cited!!.memorySourceLanguage)
    }

    @Test fun noReceiptFailureEmptyOrUnrelatedToolNeverLabelMemory() {
        val cases = listOf(emptyList(), listOf(record(success = false)), listOf(record("not JSON")),
            listOf(record("""{"status":"ok","entries":[],"related":[]}""")),
            listOf(record("""{"status":"unavailable","entries":[{}]}""")),
            listOf(record(name = "read_saved_file")))
        cases.forEach { assertNull(reply(it).cited!!.memorySourceLanguage) }
    }

    @Test fun researchKeepsItsOwnVerificationPresentation() {
        val raw = """{"mode":"research","answer":"Indigo orchard fixture","citations":[]}"""
        assertNull(reply(listOf(record()), raw = raw).cited!!.memorySourceLanguage)
    }
}
