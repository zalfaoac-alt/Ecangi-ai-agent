package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CouncilReceiptTest {
    private fun record(output: String, success: Boolean = true) =
        ToolExecutionRecord("1", "council_ask", success, output)

    private val answered = """{"success":true,"verdict":"NUMBERS_DIFFER","shared_words_percent":40,
        "numbers_only_in":{"DeepSeek":["384400"],"Gemini":["400000"]},"comparison_limits":["AMBIGUOUS_SEPARATOR"],
        "members":[
        {"name":"DeepSeek","untrusted_answer":"About 384400 km","truncated":false,"full_length":15,
        "provider_cut":false},
        {"name":"Gemini","untrusted_answer":"About 400000 km","truncated":true,"full_length":9000,
        "provider_cut":true}]}"""

    @Test fun everyRealAnswerAndEveryCutIsShownWhateverTheModelSaysNext() {
        val text = CouncilReceipt.block(listOf(record(answered)))
        assertTrue(text, text.contains("About 384400 km") && text.contains("About 400000 km"))
        assertTrue(text, text.contains("cut to 15 of 9000") && text.contains("stopped at its output limit"))
        assertTrue(text, text.contains("Numbers only in DeepSeek") && text.contains("read in two ways") &&
            !Regex("[A-Z]+_[A-Z]+").containsMatchIn(text))
        assertTrue(text, text.contains("not proof"))
    }

    @Test fun aFailedMemberIsShownAsFailedWithItsReason() {
        val json = """{"success":true,"verdict":"SINGLE_ANSWER","shared_words_percent":0,
            "members":[{"name":"A","untrusted_answer":"fine","truncated":false,"full_length":4},
            {"name":"B","error_code":"HTTP_402"}]}"""
        val text = CouncilReceipt.block(listOf(record(json)))
        assertTrue(text, text.contains("B: failed (its credit has run out)"))
        val arabic = speaking("ar") { CouncilReceipt.block(listOf(record(json))) }
        assertTrue(arabic, arabic.contains("B: فشل (رصيده انتهى)") && !arabic.contains("failed"))
    }

    @Test fun aRefusalBeforeAnythingWasSentSaysNothingWasSent() {
        val text = CouncilReceipt.block(listOf(record("""{"success":false,"error_code":"TOO_MANY_CALLS"}""", false)))
        assertTrue(text, text.contains("nothing was sent") && text.contains("limit for this hour"))
    }

    @Test fun anOwnerRefusalAndOtherToolsProduceNoBlock() {
        assertEquals("", CouncilReceipt.block(listOf(record("APPROVAL_REQUIRED_OR_DENIED", false))))
        assertEquals("", CouncilReceipt.block(listOf(ToolExecutionRecord("2", "recall", true, answered))))
    }
}
